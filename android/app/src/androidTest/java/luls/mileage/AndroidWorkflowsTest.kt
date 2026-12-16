package luls.mileage

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AndroidWorkflowsTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun trip() = JSONObject().put("id",UUID.randomUUID().toString()).put("source","manual").put("started_at","2026-12-15T10:00:00Z")
        .put("ended_at","2026-12-15T10:30:00Z").put("timezone","UTC").put("origin","Workshop").put("destination","Client").put("measured_m","0").put("estimated_m","0")
        .put("corrected_m","16093.44").put("rate","0.725").put("parking_minor",250).put("tolls_minor",125).put("classification","business").put("provenance","user").put("version",1).put("server_revision",0).put("deleted",false)
    @Before fun reset(){context.deleteDatabase("mileage.db");context.getSharedPreferences("address-settings",Context.MODE_PRIVATE).edit().putBoolean("enabled",false).commit()}
    @Test fun homeMapLoadsWithoutLoginAndRendersLiveTiles(){
        context.getSharedPreferences("recording-setup",Context.MODE_PRIVATE).edit().putBoolean("completed",true).commit()
        androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun web(view:android.view.View):android.webkit.WebView? {
                if(view is android.webkit.WebView)return view
                if(view is android.view.ViewGroup)for(i in 0 until view.childCount){val found=web(view.getChildAt(i));if(found!=null)return found}
                return null
            }
            var ready=false;val until=System.currentTimeMillis()+90_000
            while(!ready&&System.currentTimeMillis()<until){
                val latch=java.util.concurrent.CountDownLatch(1)
                scenario.onActivity { activity ->
                    val map=web(activity.window.decorView)
                    if(map==null)latch.countDown() else map.evaluateJavascript("!!(document.querySelector('#map[data-route-ready=true]') && [...document.querySelectorAll('.leaflet-tile-loaded')].some(t=>t.naturalWidth===256&&t.naturalHeight===256))") { value -> ready=value=="true";latch.countDown() }
                }
                latch.await(5,java.util.concurrent.TimeUnit.SECONDS);if(!ready)Thread.sleep(1000)
            }
            assertTrue("Native map must initialize and load a real OSM tile without login",ready)
            assertNull(context.getSystemService(android.app.job.JobScheduler::class.java).getPendingJob(7201))
        }
    }
    @Test fun localRecordsSurviveReopenWithoutAnOutbox(){
        val t=trip();Store(context).use{it.saveTrip(t);it.updateTrip(t.getString("id"),JSONObject().put("purpose","Client visit"))}
        Store(context).use{store->assertEquals("Client visit",store.trips().single().getString("purpose"));store.readableDatabase.rawQuery("SELECT COUNT(*) FROM outbox",null).use{it.moveToFirst();assertEquals(0,it.getInt(0))};assertEquals(1100L,LocalReports.minor(store.trips().single()))}
    }
    @Test fun backupRestoreRetainsRatesAndExpenses(){
        var backup="";Store(context).use{it.saveTrip(trip());backup=it.backup()};context.deleteDatabase("mileage.db")
        Store(context).use{it.restoreBackup(JSONObject(backup));assertEquals(1100L,LocalReports.minor(it.trips().single()));assertEquals("16093.44",tripDistance(it.trips().single()))}
    }
    @Test fun multipagePdfRendersAndExcludesPersonalOnlySelection(){
        val trips=(1..30).map{trip().put("origin","Long place name ".repeat(25))};val bytes=LocalReports.pdf(trips,"All dates")
        assertTrue(String(bytes.take(5).toByteArray())=="%PDF-")
        val file=File(context.cacheDir,"test-report.pdf");file.writeBytes(bytes)
        try{PdfRenderer(ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)).use{renderer->assertTrue(renderer.pageCount>1);renderer.openPage(0).use{assertEquals(595,it.width)}}}finally{file.delete()}
        assertThrows(IllegalArgumentException::class.java){LocalReports.pdf(listOf(trip().put("classification","personal")),"All")}
    }
}
