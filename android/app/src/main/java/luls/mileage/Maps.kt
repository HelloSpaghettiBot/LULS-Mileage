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

/** Direct public providers, no account, cookies or private API. Serialized and cached. */
class MapRequests(private val context: Context, private val store: Store) {
    companion object {
        private val lock = java.util.concurrent.locks.ReentrantLock()
        private var nextRequest = 0L
        private val cache = object : LinkedHashMap<String, Pair<Long, JSONObject>>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, JSONObject>>?) = size > 128
        }
    }
    private fun fetch(url: String): JSONObject {
        lock.lock()
        try {
            val now = android.os.SystemClock.elapsedRealtime()
            cache[url]?.let { if (it.first > now) return JSONObject(it.second.toString()) }
            Thread.sleep((nextRequest - now).coerceAtLeast(0))
            val connection = URI(url).toURL().openConnection() as HttpURLConnection
            connection.connectTimeout = 15000; connection.readTimeout = 25000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "LULS-Mileage/0.2.0 (+https://luls.lol/mileage/)")
            try {
                require(connection.responseCode in 200..299) { "Map service unavailable. Try again later or enter miles manually." }
                val text = connection.inputStream.use { input ->
                    val buffer = java.io.ByteArrayOutputStream(); val chunk = ByteArray(8192)
                    while (true) { val n = input.read(chunk); if (n < 0) break; require(buffer.size() + n <= 4_194_304) { "Map response too large" }; buffer.write(chunk, 0, n) }
                    buffer.toString("UTF-8")
                }
                return JSONObject(text).also { cache[url] = (android.os.SystemClock.elapsedRealtime() + 900_000) to JSONObject(it.toString()) }
            } finally { nextRequest = android.os.SystemClock.elapsedRealtime() + 1100; connection.disconnect() }
        } finally { lock.unlock() }
    }
    private fun validPoint(p: JSONObject): JSONObject {
        val lat = p.getDouble("lat"); val lon = p.getDouble("lon")
        require(lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) { "Invalid map location" }
        return p
    }
    private fun places(data: JSONObject): JSONArray {
        val result = JSONArray(); val features = data.optJSONArray("features") ?: return result
        for (i in 0 until minOf(5, features.length())) {
            val feature = features.getJSONObject(i); val props = feature.getJSONObject("properties")
            val coordinates = feature.getJSONObject("geometry").getJSONArray("coordinates")
            val street = listOf("housenumber", "street").map { props.optString(it) }.filter { it.isNotBlank() }.joinToString(" ")
            val city = listOf("city", "town", "village").map { props.optString(it) }.firstOrNull { it.isNotBlank() } ?: ""
            val label = (listOf(props.optString("name"), street, city) + listOf("state", "postcode", "country").map { props.optString(it) }).filter { it.isNotBlank() }.distinct().joinToString(", ").take(500)
            if (label.isNotBlank()) result.put(validPoint(JSONObject().put("label", label).put("lon", coordinates.getDouble(0)).put("lat", coordinates.getDouble(1))))
        }
        return result
    }
    private fun leg(a: JSONObject, b: JSONObject): JSONObject {
        validPoint(a); validPoint(b)
        fun point(p: JSONObject) = String.format(java.util.Locale.US, "%.6f,%.6f", p.getDouble("lon"), p.getDouble("lat"))
        val data = fetch("https://routing.openstreetmap.de/routed-car/route/v1/driving/" + point(a) + ";" + point(b) + "?overview=full&geometries=geojson&steps=false")
        require(data.optString("code") == "Ok" && (data.optJSONArray("routes")?.length() ?: 0) > 0) { "No driving route found. Choose nearby road locations or enter miles manually." }
        val route = data.getJSONArray("routes").getJSONObject(0)
        val meters = route.getDouble("distance"); val seconds = route.getDouble("duration")
        require(meters.isFinite() && meters > 0 && meters <= 100_000_000 && seconds.isFinite() && seconds > 0 && seconds <= 31_536_000) { "Invalid driving route" }
        val points = route.getJSONObject("geometry").getJSONArray("coordinates"); require(points.length() >= 2)
        val stride = maxOf(1, kotlin.math.ceil((points.length()-1)/1999.0).toInt()); val geometry = JSONArray()
        fun append(i: Int) { val p = points.getJSONArray(i); require(p.length() == 2); validPoint(JSONObject().put("lon", p.getDouble(0)).put("lat", p.getDouble(1))); geometry.put(p) }
        for (i in 0 until points.length() step stride) append(i)
        if ((points.length()-1) % stride != 0) append(points.length()-1)
        return JSONObject().put("distance", java.math.BigDecimal.valueOf(meters).setScale(3, java.math.RoundingMode.HALF_UP).toPlainString()).put("duration", seconds).put("geometry", geometry)
    }
    fun request(path: String, body: JSONObject): JSONObject {
        return when (path) {
            "/maps/search" -> {
                val query = body.getString("query").trim(); require(query.length in 3..200) { "Enter an address and city (3–200 characters)." }
                JSONObject().put("places", places(fetch("https://photon.komoot.io/api/?q=" + java.net.URLEncoder.encode(query, "UTF-8") + "&limit=5&lang=en")))
            }
            "/maps/reverse" -> {
                validPoint(body)
                val found = places(fetch("https://photon.komoot.io/reverse?lat=${body.getDouble("lat")}&lon=${body.getDouble("lon")}&limit=1&lang=en&radius=0.2"))
                JSONObject().put("place", if (found.length() == 0) JSONObject.NULL else found.getJSONObject(0).put("lat", body.getDouble("lat")).put("lon", body.getDouble("lon")))
            }
            "/maps/route" -> {
                val a = validPoint(body.getJSONObject("origin")); val b = validPoint(body.getJSONObject("destination")); val round = body.optBoolean("round_trip")
                require(kotlin.math.abs(a.getDouble("lat") - b.getDouble("lat")) + kotlin.math.abs(a.getDouble("lon") - b.getDouble("lon")) >= 0.000001) { "Choose different departure and destination places." }
                val out = leg(a, b); val back = if (round) leg(b, a) else null
                val geometry = out.getJSONArray("geometry"); back?.getJSONArray("geometry")?.let { for (i in 0 until it.length()) geometry.put(it.getJSONArray(i)) }
                val total = out.getString("distance").toBigDecimal() + (back?.getString("distance") ?: "0").toBigDecimal()
                require(total <= "100000000".toBigDecimal())
                val plan = JSONObject().put("origin", a).put("destination", b).put("round_trip", round).put("provider", "OSRM / FOSSGIS")
                    .put("outbound_m", out.getString("distance")).put("return_m", back?.getString("distance") ?: "0")
                    .put("duration_s", kotlin.math.round(out.getDouble("duration") + (back?.getDouble("duration") ?: 0.0)).toLong())
                    .put("geometry", geometry).put("calculated_at", Instant.now().toString())
                JSONObject().put("distance_m", total.toPlainString()).put("planned_route", plan).put("attribution", "Driving route: OSRM / FOSSGIS. Data © OpenStreetMap contributors.")
            }
            else -> error("Unsupported map action")
        }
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
            settings.userAgentString = settings.userAgentString + " LULS-Mileage/0.2.0 (+https://luls.lol/mileage/)"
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
