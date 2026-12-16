package luls.mileage

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import org.json.JSONObject
import org.json.JSONArray
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID

@Composable fun DriveDetails(store:Store,existing:JSONObject?,vehicles:List<JSONObject>,close:()->Unit,save:(JSONObject)->Unit){
 val context=LocalContext.current;val scope=rememberCoroutineScope();val zone=ZoneId.systemDefault()
 var origin by remember{mutableStateOf(existing?.optString("origin")?:"")};var destination by remember{mutableStateOf(existing?.optString("destination")?:"")}
 var purpose by remember{mutableStateOf(existing?.optString("purpose")?:"")};var notes by remember{mutableStateOf(existing?.optString("notes")?:"")}
 var start by remember{mutableStateOf(existing?.getString("started_at")?.let(Instant::parse)?.atZone(zone)?:ZonedDateTime.now(zone))}
 var miles by remember{mutableStateOf(existing?.let{tripDistance(it).toBigDecimal().divide(BigDecimal("1609.344"),3,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()}?:"")}
 var rate by remember{mutableStateOf(existing?.optString("rate")?:store.meta("rate")?:"0")}
 var parking by remember{mutableStateOf(BigDecimal.valueOf(existing?.optLong("parking_minor")?:0,2).toPlainString())}
 var tolls by remember{mutableStateOf(BigDecimal.valueOf(existing?.optLong("tolls_minor")?:0,2).toPlainString())}
 var distanceEdited by remember{mutableStateOf(false)};var classification by remember{mutableStateOf(existing?.optString("classification")?:"unclassified")}
 var vehicle by remember{mutableStateOf(existing?.optString("vehicle_id")?:vehicles.filter{!it.optBoolean("archived")&&!it.optBoolean("deleted")}.singleOrNull()?.getString("id")?:"")}
 var vehicleMenu by remember{mutableStateOf(false)};var advanced by remember{mutableStateOf(false)};var deleting by remember{mutableStateOf(false)}
 var segments by remember{mutableStateOf(JSONArray())};var position by remember{mutableStateOf<JSONObject?>(null)}
 var resolving by remember{mutableStateOf(false)};var error by remember{mutableStateOf<String?>(null)}
 val plan=existing?.optJSONObject("planned_route")
 LaunchedEffect(existing?.optString("id")){
  withContext(Dispatchers.IO){segments=plan?.let{JSONArray().put(it.getJSONArray("geometry"))}?:existing?.let{routeSegments(store.route(it.getString("id")))}?:JSONArray()}
  if(existing!=null){resolving=true;withContext(Dispatchers.IO){AutoAddresses(context,store).fillTrip(existing.getString("id"))};val latest=withContext(Dispatchers.IO){store.trips().firstOrNull{it.getString("id")==existing.getString("id")}};if(origin.isBlank())origin=latest?.optString("origin")?:"";if(destination.isBlank())destination=latest?.optString("destination")?:"";resolving=false}
  else runCatching{currentGps(context,store)}.getOrNull()?.let{point->position=point;if(AddressConsent.enabled(context)){runCatching{withContext(Dispatchers.IO){MapRequests(context,store).request("/maps/reverse",JSONObject().put("lat",point.getDouble("lat")).put("lon",point.getDouble("lon")))}}.getOrNull()?.optJSONObject("place")?.let{if(origin.isBlank())origin=it.getString("label")}}}
 }
 Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)){
  Surface(Modifier.fillMaxSize()){Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)){
   Row(Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=10.dp),horizontalArrangement=Arrangement.SpaceBetween){Column(Modifier.weight(1f)){Text(if(existing==null)"Add a drive" else "Drive details",style=MaterialTheme.typography.titleLarge);Text(if(existing?.optString("source") in setOf("automatic_android","manual_android_gps"))"GPS recorded · edit anything below" else if(plan!=null)"Road estimate" else "Manual entry",style=MaterialTheme.typography.bodySmall)};TextButton(onClick=close){Text("Close")}}
   Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
    Card(Modifier.fillMaxWidth()){OpenRouteMap(segments,plan!=null,position,height=240.dp,viewKey=existing?.optString("id")?:"new")}
    if(resolving)LinearProgressIndicator(Modifier.fillMaxWidth())
    if(existing!=null&&(origin.isBlank()||destination.isBlank()))Text(if(AddressConsent.enabled(context))"Place names fill from GPS when the address service is available. You can type a name instead." else "Enable GPS place names in Settings to fill departure and destination automatically.",style=MaterialTheme.typography.bodySmall)
    OutlinedTextField(origin,{origin=it.take(500)},label={Text("Leaving from")},modifier=Modifier.fillMaxWidth(),minLines=1,maxLines=3)
    OutlinedTextField(destination,{destination=it.take(500)},label={Text("Destination")},modifier=Modifier.fillMaxWidth(),minLines=1,maxLines=3)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
     OutlinedButton(modifier=Modifier.weight(1f),onClick={DatePickerDialog(context,{_,y,m,d->start=LocalDate.of(y,m+1,d).atTime(start.toLocalTime()).atZone(zone)},start.year,start.monthValue-1,start.dayOfMonth).show()}){Text(start.format(DateTimeFormatter.ofPattern("MMM d, yyyy")))}
     OutlinedButton(modifier=Modifier.weight(1f),onClick={TimePickerDialog(context,{_,h,m->start=start.withHour(h).withMinute(m)},start.hour,start.minute,false).show()}){Text(start.format(DateTimeFormatter.ofPattern("h:mm a")))}
    }
    OutlinedTextField(miles,{miles=it;distanceEdited=true},label={Text("Distance · miles")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),singleLine=true,modifier=Modifier.fillMaxWidth())
    if(existing!=null)Text("GPS/original: %.2f mi · original measurements are preserved".format(existing.getString("measured_m").toDouble()/1609.344),style=MaterialTheme.typography.bodySmall)
    Text("Drive type",style=MaterialTheme.typography.titleMedium)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){FilterChip(selected=classification=="business",onClick={classification="business"},label={Text("Business")});FilterChip(selected=classification=="personal",onClick={classification="personal"},label={Text("Personal")});FilterChip(selected=classification=="unclassified",onClick={classification="unclassified"},label={Text("Review")})}
    Text("Business drives are included in your PDF reports. Personal drives stay out of reports.",style=MaterialTheme.typography.bodySmall)
    OutlinedTextField(purpose,{purpose=it.take(200)},label={Text("Purpose · optional")},modifier=Modifier.fillMaxWidth())
    Box{OutlinedButton(onClick={vehicleMenu=true},modifier=Modifier.fillMaxWidth()){Text("Vehicle · "+(vehicles.firstOrNull{it.getString("id")==vehicle}?.getString("name")?:"Unassigned"))};DropdownMenu(expanded=vehicleMenu,onDismissRequest={vehicleMenu=false}){DropdownMenuItem(text={Text("Unassigned")},onClick={vehicle="";vehicleMenu=false});for(v in vehicles.filter{!it.optBoolean("archived")||it.getString("id")==vehicle})DropdownMenuItem(text={Text(v.getString("name"))},onClick={vehicle=v.getString("id");vehicleMenu=false})}}
    OutlinedTextField(rate,{rate=it},label={Text("USD per mile")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),singleLine=true,modifier=Modifier.fillMaxWidth())
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
     OutlinedTextField(parking,{parking=it},label={Text("Parking · USD")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),singleLine=true,modifier=Modifier.weight(1f))
     OutlinedTextField(tolls,{tolls=it},label={Text("Tolls · USD")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),singleLine=true,modifier=Modifier.weight(1f))
    }
    TextButton(onClick={advanced=!advanced}){Text(if(advanced)"Hide private notes" else "Private notes")}
    if(advanced)OutlinedTextField(notes,{notes=it.take(5000)},label={Text("Private notes · excluded from PDF")},modifier=Modifier.fillMaxWidth(),minLines=3)
    if(existing!=null)TextButton(onClick={deleting=true}){Text("Delete drive",color=MaterialTheme.colorScheme.error)}
    error?.let{Text(it,color=MaterialTheme.colorScheme.error)};Spacer(Modifier.height(12.dp))
   }
   Button(modifier=Modifier.fillMaxWidth().padding(18.dp),onClick={try{
    val savedRate=BigDecimal(rate);require(savedRate>=BigDecimal.ZERO&&savedRate<=BigDecimal("100")&&savedRate.scale()<=4){"Enter USD/mile from 0 to 100 with up to four decimal places."}
    fun cents(value:String):Long{val n=BigDecimal(value);require(n>=BigDecimal.ZERO&&n<=BigDecimal("1000000")&&n.scale()<=2){"Expenses must be from 0 to 1000000 USD with up to two decimal places."};return n.movePointRight(2).longValueExact()}
    val parkingCents=cents(parking);val tollCents=cents(tolls)
    val started=start.toInstant();val t=existing?.let{JSONObject(it.toString())}?:JSONObject().put("id",UUID.randomUUID().toString()).put("source","manual").put("measured_m","0").put("estimated_m","0").put("timezone",zone.id).put("rate",store.meta("rate")?:"0").put("deleted",false).put("server_revision",0)
    if(existing==null||distanceEdited){val n=BigDecimal(miles);require(n>=BigDecimal.ZERO&&n<=BigDecimal("62137.119")){"Enter a valid distance in miles."};t.put("corrected_m",n.multiply(BigDecimal("1609.344")).setScale(6,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString())}
    val duration=existing?.let{Duration.between(Instant.parse(it.getString("started_at")),Instant.parse(it.getString("ended_at")))}?:Duration.ZERO
    t.put("rate",savedRate.toPlainString()).put("parking_minor",parkingCents).put("tolls_minor",tollCents)
    t.put("started_at",started.toString()).put("ended_at",started.plus(duration).toString()).put("origin",origin).put("destination",destination).put("classification",classification).put("provenance","user").put("purpose",purpose).put("notes",notes).put("version",(existing?.optInt("version")?:0)+1)
    t.remove("vehicle_id");if(vehicle.isNotBlank())t.put("vehicle_id",vehicle);save(t)
   }catch(e:Exception){error=e.message?:"Check your drive details."}}){Text("Save drive")}
  }}
 }
 if(deleting&&existing!=null)AlertDialog(onDismissRequest={deleting=false},title={Text("Delete this drive?")},text={Text("It will be excluded from reports. You can restore it from Settings.")},confirmButton={TextButton(onClick={save(JSONObject(existing.toString()).put("deleted",true).put("version",existing.optInt("version")+1));deleting=false}){Text("Delete")}},dismissButton={TextButton(onClick={deleting=false}){Text("Cancel")}})
}
