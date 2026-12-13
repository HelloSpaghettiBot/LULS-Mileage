package luls.mileage

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

fun gpsPoint(location: Location) = JSONObject().put("lat",location.latitude).put("lon",location.longitude).put("accuracy",location.accuracy.toDouble()).put("utcMs",location.time)

/** One foreground fix, cancelled on leaving the screen; no geocoder/network call. */
@SuppressLint("MissingPermission")
suspend fun currentGps(context: Context, store: Store): JSONObject? {
    if(context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED && context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED) error("Allow location access to center your map.")
    val manager=context.getSystemService(LocationManager::class.java)
    val recent=mutableListOf<JSONObject>()
    store.meta("mapFix")?.let { runCatching { JSONObject(it) }.getOrNull()?.let(recent::add) }
    for(provider in listOf(LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER)) runCatching { manager.getLastKnownLocation(provider) }.getOrNull()?.let { recent.add(gpsPoint(it)) }
    val cached=recent.filter { System.currentTimeMillis()-it.optLong("utcMs") in 0L..120_000L && it.optDouble("accuracy",10000.0)<=100 }.minByOrNull { it.optDouble("accuracy") }
    if(cached!=null)return cached
    val result=withTimeoutOrNull(20_000) {
        suspendCancellableCoroutine<Location?> { continuation ->
            val listener=object:LocationListener {
                override fun onLocationChanged(location:Location){if(continuation.isActive){manager.removeUpdates(this);continuation.resume(location)}}
                @Deprecated("Android legacy callback") override fun onStatusChanged(provider:String?,status:Int,extras:android.os.Bundle?){}
                override fun onProviderEnabled(provider:String){}
                override fun onProviderDisabled(provider:String){}
            }
            continuation.invokeOnCancellation { manager.removeUpdates(listener) }
            var requested=false
            for(provider in listOf(LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER)) {
                if(manager.isProviderEnabled(provider))try{@Suppress("DEPRECATION") manager.requestSingleUpdate(provider,listener,Looper.getMainLooper());requested=true}catch(_:Exception){}
            }
            if(!requested&&continuation.isActive)continuation.resume(null)
        }
    }
    return result?.let(::gpsPoint)?.also { store.putMeta("mapFix",it.toString()) }
}

fun routeSegments(points: JSONArray): JSONArray {
    val result=JSONArray();var segment=JSONArray()
    for(i in 0 until points.length()) {
        val p=points.getJSONObject(i);if(!p.optBoolean("accepted"))continue
        val flags=p.optJSONArray("flags")?.toString() ?: ""
        if(segment.length()>0&&(flags.contains("coverage_gap")||flags.contains("recovered_without_bridge"))){result.put(segment);segment=JSONArray()}
        segment.put(JSONArray().put(p.getDouble("lon")).put(p.getDouble("lat")))
    }
    if(segment.length()>0)result.put(segment)
    return result
}

@Composable fun DriveMap(store:Store,trips:List<JSONObject>,requestPermission:()->Unit,calculate:()->Unit,edit:(JSONObject)->Unit) {
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var position by remember { mutableStateOf(store.meta("mapFix")?.let { runCatching{JSONObject(it)}.getOrNull() }) }
    var selected by remember { mutableStateOf<String?>(null) }
    var segments by remember { mutableStateOf(JSONArray()) }
    var locating by remember { mutableStateOf(false) };var error by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) };var focus by remember { mutableIntStateOf(0) }
    val trip=trips.firstOrNull { it.getString("id")==selected }
    fun locate(){if(locating)return;focus++;selected=null;locating=true;error=null;scope.launch{try{position=currentGps(context,store);if(position==null)error="Waiting for GPS. Turn on device location, then try again."}catch(e:Exception){if(e is CancellationException)throw e;error=e.message}finally{locating=false}}}
    LaunchedEffect(Unit){locate()}
    LaunchedEffect(selected){segments=withContext(Dispatchers.IO){trip?.optJSONObject("planned_route")?.let { JSONArray().put(it.getJSONArray("geometry")) } ?: trip?.let { routeSegments(store.route(it.getString("id"))) } ?: JSONArray()}}
    Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Card(Modifier.fillMaxWidth()){OpenRouteMap(segments,trip?.optJSONObject("planned_route")!=null,if(trip==null)position else null,height=360.dp,viewKey=selected?:"current-$focus")}
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(enabled=!locating,onClick={locate()},modifier=Modifier.weight(1f)){Text(if(locating)"Finding GPS…" else "My location")}
            Button(onClick=calculate,modifier=Modifier.weight(1f)){Text("Plan a drive")}
        }
        error?.let{Text(it,color=MaterialTheme.colorScheme.error);TextButton(onClick=requestPermission){Text("Location settings")}}
        Text("OpenStreetMap",style=MaterialTheme.typography.titleMedium)
        Text("View your GPS position or choose a recorded drive. Departure, destination, time and mileage come from GPS; place names can be edited.",style=MaterialTheme.typography.bodyMedium)
        Box { OutlinedButton(onClick={menu=true},modifier=Modifier.fillMaxWidth()){Text(trip?.let{it.optString("origin").ifBlank{"Recorded departure"}+" → "+it.optString("destination").ifBlank{"Recorded destination"}} ?: "Your location · choose a drive")}
            DropdownMenu(expanded=menu,onDismissRequest={menu=false}) {
                DropdownMenuItem(text={Text("My GPS location")},onClick={selected=null;menu=false})
                for(t in trips.take(40))DropdownMenuItem(text={Text(t.getString("started_at").take(10)+" · "+t.optString("origin").ifBlank{"Recorded departure"}+" → "+t.optString("destination").ifBlank{"Recorded destination"})},onClick={selected=t.getString("id");menu=false})
            }
        }
        trip?.let { t -> Card(Modifier.fillMaxWidth()){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
            Text("%.2f miles".format(tripDistance(t).toDouble()/1609.344),style=MaterialTheme.typography.headlineSmall)
            Text(t.optString("origin").ifBlank{"GPS departure · address pending"});Text("↓");Text(t.optString("destination").ifBlank{"GPS destination · address pending"})
            Button(onClick={edit(t)}){Text("Review or edit drive")}
        }} }
        Text("Map tiles © OpenStreetMap contributors. Only the area you view is loaded.",style=MaterialTheme.typography.bodySmall)
    }
}

@Composable fun HomeMapCard(store:Store,open:()->Unit){
 val context=LocalContext.current;var position by remember{mutableStateOf(store.meta("mapFix")?.let{runCatching{JSONObject(it)}.getOrNull()})}
 LaunchedEffect(Unit){runCatching{currentGps(context,store)}.getOrNull()?.let{position=it}}
 Card(Modifier.fillMaxWidth()){Column{OpenRouteMap(JSONArray(),false,position,height=200.dp,viewKey="home");Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp),horizontalArrangement=Arrangement.SpaceBetween){Column{Text("OpenStreetMap",style=MaterialTheme.typography.titleMedium);Text("Your GPS position and drives",style=MaterialTheme.typography.bodySmall)};TextButton(onClick=open){Text("Open map →")}}}}
}
