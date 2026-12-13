package luls.mileage

import android.app.job.*
import android.content.ComponentName
import android.content.Context
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** The live pilot owner approved Photon endpoint lookup; other servers require phone opt-in. */
object AddressConsent {
    fun applyLiveAuthorization(context:Context,apiUrl:String?){
        if(apiUrl?.trimEnd('/')!=LiveServer.API||TokenVault(context).get()==null)return
        val preferences=context.getSharedPreferences("address-settings",Context.MODE_PRIVATE)
        // Preserve an explicit Settings choice, including a previous opt-out.
        if(!preferences.contains("enabled"))set(context,true)
    }
    fun enabled(context:Context)=context.getSharedPreferences("address-settings",Context.MODE_PRIVATE).getBoolean("enabled",false)
    fun decided(context:Context)=context.getSharedPreferences("address-settings",Context.MODE_PRIVATE).contains("enabled")
    fun set(context:Context,enabled:Boolean){context.getSharedPreferences("address-settings",Context.MODE_PRIVATE).edit().putBoolean("enabled",enabled).apply();if(enabled)AddressJobs.enqueue(context)else context.getSystemService(JobScheduler::class.java).cancel(7203)}
}
class AutoAddresses(private val context:Context,private val store:Store){
    companion object{private val lock=ReentrantLock()}
    fun fillTrip(id:String,force:Boolean=false)=lock.withLock{
        if(!AddressConsent.enabled(context)||TokenVault(context).get()==null)return@withLock
        val trip=store.trips().firstOrNull{it.getString("id")==id&&!it.optBoolean("deleted")}?:return@withLock
        if(trip.optString("origin").isNotBlank()&&trip.optString("destination").isNotBlank())return@withLock
        val last=store.meta("addressAttempt:$id")?.toLongOrNull()?:0
        if(!force&&System.currentTimeMillis()-last<300_000)return@withLock
        val route=store.route(id)
        val points=(0 until route.length()).map(route::getJSONObject).filter{it.optBoolean("accepted")&&it.optDouble("accuracy",10000.0)<=100}
        if(points.isEmpty())return@withLock
        store.putMeta("addressAttempt:$id",System.currentTimeMillis().toString())
        val requests=MapRequests(context,store)
        fun label(point:JSONObject):String=try{
            if(!AddressConsent.enabled(context))"" else requests.request("/maps/reverse",JSONObject().put("lat",point.getDouble("lat")).put("lon",point.getDouble("lon"))).optJSONObject("place")?.optString("label")?:""
        }catch(_:Exception){""}
        val origin=if(trip.optString("origin").isBlank())label(points.first())else ""
        val destination=if(trip.optString("destination").isBlank())label(points.last())else ""
        store.fillMissingLabels(id,origin,destination)
    }
    fun fillMissing(maximum:Int=2){
        if(!AddressConsent.enabled(context)||TokenVault(context).get()==null)return
        for(trip in store.trips().filter{!it.optBoolean("deleted")&&(it.optString("origin").isBlank()||it.optString("destination").isBlank())&&it.optString("source") in setOf("automatic_android","manual_android_gps")}.take(maximum))fillTrip(trip.getString("id"))
    }
}
object AddressJobs{
    fun enqueue(context:Context){if(!AddressConsent.enabled(context))return;context.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(7203,ComponentName(context,AddressJobService::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(5_000).build())}
}
class AddressJobService:JobService(){
    private val executor=Executors.newSingleThreadExecutor();private val running=java.util.concurrent.ConcurrentHashMap<JobParameters,Boolean>()
    override fun onStartJob(params:JobParameters):Boolean{running[params]=true;executor.execute{try{if(AddressConsent.enabled(this))Store(this).use{AutoAddresses(this,it).fillMissing()}}catch(_:Exception){};if(running.remove(params)==true)jobFinished(params,false)};return true}
    override fun onStopJob(params:JobParameters):Boolean{running.remove(params);return false}
    override fun onDestroy(){running.clear();executor.shutdown();super.onDestroy()}
}
