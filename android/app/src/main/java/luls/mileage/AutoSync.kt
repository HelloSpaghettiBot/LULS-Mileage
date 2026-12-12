package luls.mileage

import android.app.job.*
import android.content.ComponentName
import android.content.Context
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Disabled until the user explicitly opts in on the sign-in screen. */
object AutoSync {
    const val SEND_JOB = 7201
    const val PERIODIC_JOB = 7202
    fun enabled(context: Context) = context.getSharedPreferences("sync-settings", Context.MODE_PRIVATE).getBoolean("enabled", false)
    fun enable(context: Context) {
        context.getSharedPreferences("sync-settings", Context.MODE_PRIVATE).edit().putBoolean("enabled", true).apply()
        schedule(context); enqueue(context)
    }
    fun disable(context: Context) {
        context.getSharedPreferences("sync-settings", Context.MODE_PRIVATE).edit().putBoolean("enabled", false).apply()
        context.getSystemService(JobScheduler::class.java).apply { cancel(SEND_JOB); cancel(PERIODIC_JOB) }
    }
    fun schedule(context: Context) {
        if (!enabled(context)) return
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(PERIODIC_JOB) == null) scheduler.schedule(JobInfo.Builder(PERIODIC_JOB, ComponentName(context, SyncJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).setPeriodic(15 * 60_000L)
            .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build())
    }
    fun enqueue(context: Context) {
        if (!enabled(context)) return
        context.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(SEND_JOB, ComponentName(context, SyncJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(10_000)
            .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build())
    }
}
class SyncJobService : JobService() {
    private val executor = Executors.newSingleThreadExecutor()
    private val runs = java.util.concurrent.ConcurrentHashMap<JobParameters, AtomicBoolean>()
    override fun onStartJob(params: JobParameters): Boolean {
        val stopped = AtomicBoolean(false)
        runs[params] = stopped
        executor.execute {
            var retry = false
            try { if (AutoSync.enabled(this) && TokenVault(this).get() != null) Store(this).use { NativeSync(this, it).sync() } }
            catch (_: Exception) { retry = true }
            if (!stopped.get()) jobFinished(params, retry)
            runs.remove(params)
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { runs.remove(params)?.set(true); return true }
    override fun onDestroy() { runs.values.forEach { it.set(true) }; executor.shutdown(); super.onDestroy() }
}
