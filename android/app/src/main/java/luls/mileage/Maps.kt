package luls.mileage

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.time.*
import java.util.UUID

/** Only explicit search/calculate actions send the entered places, never stored GPS. */
class MapRequests(private val context: Context, private val store: Store) {
    fun request(path: String, body: JSONObject): JSONObject {
        require(path in setOf("/maps/search", "/maps/route", "/maps/reverse"))
        val token = TokenVault(context).get() ?: error("Sign in to calculate road mileage. Manual entry works offline.")
        val url = store.meta("apiUrl") ?: LiveServer.API
        val connection = URI(url + path).toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 10000; connection.readTimeout = 55000
        connection.requestMethod = "POST"; connection.doOutput = true; connection.instanceFollowRedirects = false
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Authorization", "Bearer $token")
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { reader ->
                val result = StringBuilder(); val chunk = CharArray(8192)
                while (true) { val n = reader.read(chunk); if (n < 0) break; result.append(chunk, 0, n); require(result.length <= 2_097_152) { "Map response exceeds limit" } }
                result.toString()
            } ?: "{}"
            val result = JSONObject(text)
            if (code == 401) error("Sign in again to use the map calculator.")
            if (code !in 200..299) error(result.optString("detail").takeIf { it.isNotBlank() && it.length < 300 } ?: "Map request failed ($code). Try again or enter mileage manually.")
            return result
        } finally { connection.disconnect() }
    }
}

/** Convert an explicit road estimate to a local trip; never fabricate GPS points. */
fun estimatedTrip(result: JSONObject, start: Instant, purpose: String, classification: String, vehicle: String, rate: String): JSONObject {
    val plan = result.getJSONObject("planned_route")
    val distance = result.getString("distance_m").toBigDecimal()
    require(distance.signum() > 0 && distance <= "100000000".toBigDecimal())
    require(classification in setOf("business", "personal", "unclassified"))
    return JSONObject().put("id", UUID.randomUUID().toString()).put("source", "estimated")
        .put("started_at", start.toString()).put("ended_at", start.plusSeconds(plan.getLong("duration_s")).toString())
        .put("timezone", ZoneId.systemDefault().id).put("origin", plan.getJSONObject("origin").getString("label"))
        .put("destination", plan.getJSONObject("destination").getString("label"))
        .put("measured_m", "0").put("estimated_m", distance.toPlainString()).put("planned_route", plan)
        .put("classification", classification).put("provenance", "user").put("purpose", purpose)
        .put("notes", "").put("rate", rate).put("deleted", false).put("version", 1).put("server_revision", 0)
        .also { if (vehicle.isNotBlank()) it.put("vehicle_id", vehicle) }
}

@Composable private fun PlaceSearch(label: String, selected: JSONObject?, busy: Boolean, requests: MapRequests, select: (JSONObject?) -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<JSONObject>()) }
    var searching by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(selected?.optString("label")) { selected?.let { query = it.getString("label").take(200) } }
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(query, { query = it.take(200); results = emptyList(); select(null) }, enabled = !busy && !searching,
            label = { Text("Address or place, with city") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(enabled = !busy && !searching && query.trim().length >= 3, onClick = {
            searching = true; error = null
            scope.launch {
                try {
                    val data = withContext(Dispatchers.IO) { requests.request("/maps/search", JSONObject().put("query", query.trim())) }.getJSONArray("places")
                    results = (0 until data.length()).map(data::getJSONObject)
                    if (results.isEmpty()) error = "No places found. Add the city or postcode."
                } catch (e: Exception) { if (e is CancellationException) throw e; error = e.message ?: "Search unavailable" }
                finally { searching = false }
            }
        }) { Text(if (searching) "Searching…" else "Search ${label.lowercase()}") }
        selected?.let { Text("✓ ${it.getString("label")}", style = MaterialTheme.typography.bodyMedium) }
        for (place in results) TextButton(enabled = !busy && !searching, onClick = { query = place.getString("label").take(200); results = emptyList(); select(place) }) { Text(place.getString("label")) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    } }
}

@Composable fun RoutePlanner(store: Store, vehicles: List<JSONObject>, close: () -> Unit, save: (JSONObject) -> Unit) {
    val context = LocalContext.current
    val requests = remember { MapRequests(context, store) }
    val scope = rememberCoroutineScope()
    var origin by remember { mutableStateOf<JSONObject?>(null) }
    var destination by remember { mutableStateOf<JSONObject?>(null) }
    var round by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var date by remember { mutableStateOf(LocalDate.now().toString()) }
    var departure by remember { mutableStateOf(LocalTime.now().withSecond(0).withNano(0).toString()) }
    var purpose by remember { mutableStateOf("") }
    var classification by remember { mutableStateOf("unclassified") }
    var vehicle by remember { mutableStateOf("") }
    var gpsBusy by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        try {
            val point = currentGps(context, store)
            if (point != null && origin == null) {
                origin = JSONObject().put("label", "Your GPS location").put("lat", point.getDouble("lat")).put("lon", point.getDouble("lon"))
                if (AddressConsent.enabled(context)) {
                    val place = withContext(Dispatchers.IO) { runCatching { requests.request("/maps/reverse", JSONObject().put("lat", point.getDouble("lat")).put("lon", point.getDouble("lon"))).optJSONObject("place") }.getOrNull() }
                    if (origin?.optString("label") == "Your GPS location" && place != null) origin = place
                }
            }
        } catch (e: Exception) { if (e is CancellationException) throw e } finally { gpsBusy = false }
    }
    Dialog(onDismissRequest = { if (!busy) close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Calculate road mileage", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(enabled = !busy, onClick = close) { Text("Close") }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Card(Modifier.fillMaxWidth()) { OpenRouteMap(result?.getJSONObject("planned_route")?.getJSONArray("geometry")?.let { JSONArray().put(it) } ?: JSONArray(), estimated = result != null, position = origin, height = 240.dp, viewKey = if (result != null) "estimate" else "departure") }
                Text(if (gpsBusy) "Finding your GPS departure…" else "Departure uses your GPS location. Choose a destination or change either place.")
                Text("Place search: Photon / komoot. Driving routes: OSRM / FOSSGIS. Map: OpenStreetMap.", style = MaterialTheme.typography.bodySmall)
                PlaceSearch("Leaving from", origin, busy, requests) { origin = it; result = null }
                PlaceSearch("Destination", destination, busy, requests) { destination = it; result = null }
                Row { Checkbox(round, enabled = !busy, onCheckedChange = { round = it; result = null }); Text("Round trip · include the driving route back", Modifier.padding(top = 12.dp)) }
                Button(enabled = origin != null && destination != null && !busy, onClick = {
                    busy = true; result = null; error = null
                    scope.launch {
                        try { result = withContext(Dispatchers.IO) { requests.request("/maps/route", JSONObject().put("origin", origin).put("destination", destination).put("round_trip", round)) } }
                        catch (e: Exception) { if (e is CancellationException) throw e; error = e.message ?: "Route unavailable" }
                        finally { busy = false }
                    }
                }) { Text(if (busy) "Working…" else "Calculate road mileage") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                result?.let { data ->
                    val plan = data.getJSONObject("planned_route")
                    Text("%.2f miles · %s".format(data.getDouble("distance_m") / 1609.344, if (round) "round trip" else "one way"), style = MaterialTheme.typography.headlineSmall)
                    Text("Out: %.2f mi%s".format(plan.getDouble("outbound_m") / 1609.344, if (round) " · Back: %.2f mi".format(plan.getDouble("return_m") / 1609.344) else ""))
                    Text("Approx. ${kotlin.math.round(plan.getDouble("duration_s") / 60).toInt()} minutes driving, excluding stops.")

                    Text(data.getString("attribution"), style = MaterialTheme.typography.bodySmall)
                    Text("Route estimate, not recorded GPS. Save only a drive you made. A round trip saves one entry including both legs.")
                    OutlinedButton(enabled = !busy, onClick = { val day = LocalDate.parse(date); android.app.DatePickerDialog(context, { _, y, m, d -> date = LocalDate.of(y,m+1,d).toString() }, day.year, day.monthValue-1, day.dayOfMonth).show() }) { Text("Departure · " + LocalDate.parse(date).format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy"))) }
                    OutlinedButton(enabled = !busy, onClick = { val time = LocalTime.parse(departure); android.app.TimePickerDialog(context, { _, h, m -> departure = LocalTime.of(h,m).toString() }, time.hour, time.minute, false).show() }) { Text("Time · " + LocalTime.parse(departure).format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))) }
                    OutlinedTextField(purpose, { purpose = it.take(200) }, label = { Text("Purpose") }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) { for (type in listOf("unclassified", "business", "personal")) FilterChip(selected = classification == type, enabled = !busy, onClick = { classification = type }, label = { Text(if (type == "unclassified") "Review later" else type.replaceFirstChar { it.uppercase() }) }) }
                    Text("Vehicle: ${vehicles.firstOrNull { it.getString("id") == vehicle }?.getString("name") ?: "Unassigned"}")
                    Row(Modifier.fillMaxWidth()) { TextButton(enabled = !busy, onClick = { vehicle = "" }) { Text("Unassigned") } }
                    for (v in vehicles.filter { !it.optBoolean("archived") }) TextButton(enabled = !busy, onClick = { vehicle = v.getString("id") }) { Text(v.getString("name")) }
                    Button(enabled = !busy, onClick = {
                        try {
                            val start = LocalDate.parse(date).atTime(LocalTime.parse(departure)).atZone(ZoneId.systemDefault()).toInstant()
                            val trip = estimatedTrip(data, start, purpose, classification, vehicle, store.meta("rate") ?: "0")
                            busy = true; error = null
                            scope.launch {
                                try { withContext(Dispatchers.IO) { store.saveTrip(trip) }; save(trip) }
                                catch (e: Exception) { if (e is CancellationException) throw e; error = e.message ?: "Could not save drive"; busy = false }
                            }
                        } catch (e: Exception) { error = "Check departure date and time (YYYY-MM-DD, HH:mm)." }
                    }) { Text("Save estimated drive") }
                }
                Spacer(Modifier.height(32.dp))
            }
        } }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable fun OpenRouteMap(segments: JSONArray, estimated: Boolean, position: JSONObject? = null, height: Dp = 330.dp, viewKey: String = "route") {
    val context = LocalContext.current
    val payload = JSONObject().put("segments", segments).put("estimated", estimated).put("position", position).put("viewKey", viewKey).toString()
    val view = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.allowFileAccess = false; settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.userAgentString = settings.userAgentString + " LULS-Mileage/0.1.3 (+https://luls.lol/mileage/)"
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val uri = request.url
                    if (uri.scheme == "https" && uri.host == "appassets.androidplatform.net" && uri.path?.startsWith("/maps/") == true) {
                        val name = uri.lastPathSegment ?: ""
                        if (name !in setOf("route-map.html", "route-map.css", "route-map.js", "leaflet.js", "leaflet.css")) return WebResourceResponse("text/plain", "UTF-8", 404, "Not found", emptyMap(), null)
                        val type = when { name.endsWith(".js") -> "application/javascript"; name.endsWith(".css") -> "text/css"; else -> "text/html" }
                        return WebResourceResponse(type, "UTF-8", context.assets.open("maps/$name"))
                    }
                    if (uri.scheme == "https" && uri.host == "tile.openstreetmap.org") return null
                    return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), null)
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val uri = request.url
                    if (uri.scheme == "https" && uri.host == "appassets.androidplatform.net") return false
                    if (request.hasGesture() && uri.scheme == "https" && uri.host == "www.openstreetmap.org") runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    return true
                }
                override fun onPageFinished(view: WebView, url: String) { view.evaluateJavascript("window.setRoute && window.setRoute(" + (view.tag as? String ?: "{}") + ");", null) }
            }
            setOnTouchListener { v, event -> v.parent?.requestDisallowInterceptTouchEvent(event.actionMasked != android.view.MotionEvent.ACTION_UP && event.actionMasked != android.view.MotionEvent.ACTION_CANCEL); false }
            tag = payload
            loadUrl("https://appassets.androidplatform.net/maps/route-map.html")
        }
    }
    AndroidView(factory = { view }, update = { if (it.tag != payload) { it.tag = payload; it.evaluateJavascript("window.setRoute && window.setRoute($payload);", null) } }, modifier = Modifier.fillMaxWidth().height(height))
    DisposableEffect(view) { onDispose { view.stopLoading(); view.destroy() } }
}
