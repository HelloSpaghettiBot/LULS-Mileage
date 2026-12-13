package luls.mileage

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import luls.mileage.core.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.util.UUID

/** Run only against the disposable emulator; tests replace its local library. */
class AndroidWorkflowsTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    @Before fun reset() {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("appops set ${context.packageName} android:mock_location allow")).use { it.readBytes() }
        AutoSync.disable(context); context.deleteDatabase("mileage.db"); TokenVault(context).clear()
        context.getSharedPreferences("recording-setup", Context.MODE_PRIVATE).edit().clear().putBoolean("completed", true).commit()
    }
    @After fun close() {
        AutoSync.disable(context)
        context.stopService(android.content.Intent(context, RecorderService::class.java))
        scenario?.close()
        Thread.sleep(750)
    }
    private fun launch() { scenario = ActivityScenario.launch(MainActivity::class.java) }
    private fun waitFor(text: String) { compose.waitUntil(90_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() } }

    @Test fun recordingSetupCanFinishOrUseManualEntryWithoutRepeating() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        for (permission in listOf(android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION,
            android.Manifest.permission.ACTIVITY_RECOGNITION, android.Manifest.permission.ACCESS_BACKGROUND_LOCATION))
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
        if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val preferences = context.getSharedPreferences("recording-setup", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        launch()
        waitFor("Ready to record")
        compose.onNodeWithText("Use manual entry instead").performScrollTo().performClick()
        compose.onNodeWithText("Username or email").assertExists()
        compose.onNodeWithText("Not now").performClick()
        waitFor("Your miles. Your record.")
        assertTrue(preferences.getBoolean("completed", false))
        Store(context).use { assertNotEquals("true", it.meta("enabled")) }
        scenario!!.recreate()
        waitFor("Your miles. Your record.")
        compose.onNodeWithText("Settings").performClick()
        compose.onNodeWithText("Set up recording").performClick()
        waitFor("Ready to record")
        compose.onNodeWithText("Start automatic recording").performScrollTo().performClick()
        compose.onNodeWithText("Not now").performClick()
        waitFor("Your miles. Your record.")
        compose.waitUntil(60_000) { Store(context).use { it.meta("enabled") == "true" && it.meta("consent") != null } }
    }

    @Test fun roadEstimateKeepsRoundTripMetadataThroughStoreBackupAndHttpsSync() {
        val args = InstrumentationRegistry.getArguments()
        val plan = JSONObject().put("provider", "OSRM / FOSSGIS").put("round_trip", true)
            .put("origin", JSONObject().put("label", "Synthetic start").put("lat", 36.171).put("lon", -115.141))
            .put("destination", JSONObject().put("label", "Synthetic destination").put("lat", 36.172).put("lon", -115.14))
            .put("outbound_m", "1609.344").put("return_m", "2011.680").put("duration_s", 400)
            .put("geometry", org.json.JSONArray("[[-115.141,36.171],[-115.14,36.172],[-115.141,36.171]]"))
            .put("calculated_at", "2026-12-12T12:00:00Z")
        val trip = estimatedTrip(JSONObject().put("distance_m", "3621.024").put("planned_route", plan), java.time.Instant.now(), "Synthetic route estimate", "business", "", "0")
        Store(context).use { store ->
            val sync = NativeSync(context, store)
            sync.connect(requireNotNull(args.getString("apiUrl")), requireNotNull(args.getString("email")), requireNotNull(args.getString("password")), true)
            store.saveTrip(trip)
            assertEquals("0", trip.getString("measured_m"))
            assertEquals("3621.024", tripDistance(store.trips().single()))
            assertEquals(0, store.route(trip.getString("id")).length())
            val backup = Backups.validate(JSONObject(store.backup()))
            assertTrue(backup.getJSONArray("trips").getJSONObject(0).getJSONObject("planned_route").getBoolean("round_trip"))
            sync.sync()
            assertTrue(store.csv().contains("round_trip"))
            assertEquals("estimated", store.trips().single().getString("source"))
            assertTrue(store.trips().single().getJSONObject("planned_route").getBoolean("round_trip"))
            val invalid = JSONObject(backup.toString())
            invalid.getJSONArray("trips").getJSONObject(0).getJSONObject("planned_route").getJSONArray("geometry").getJSONArray(0).put(0, 181)
            assertThrows(IllegalArgumentException::class.java) { Backups.validate(invalid) }
        }
    }

    @Test fun automaticSyncJobsRequireOptInAndCancelOnDisconnect() {
        assertFalse(AutoSync.enabled(context))
        AutoSync.enqueue(context)
        val scheduler = context.getSystemService(android.app.job.JobScheduler::class.java)
        assertNull(scheduler.getPendingJob(AutoSync.SEND_JOB))
        AutoSync.enable(context)
        try {
            assertNotNull(scheduler.getPendingJob(AutoSync.SEND_JOB))
            assertTrue(scheduler.getPendingJob(AutoSync.PERIODIC_JOB)!!.isPersisted)
            Store(context).use { NativeSync(context, it).disconnect() }
            assertFalse(AutoSync.enabled(context))
            assertNull(scheduler.getPendingJob(AutoSync.SEND_JOB))
            assertNull(scheduler.getPendingJob(AutoSync.PERIODIC_JOB))
        } finally { AutoSync.disable(context) }
    }

    @Test fun manualEntryVehicleClassificationExportAndRecreation() {
        launch()
        compose.onNodeWithText("Vehicles").performClick()
        compose.onNodeWithText("Add vehicle").performClick()
        compose.onNodeWithText("Nickname").performTextInput("Work car")
        compose.onNodeWithText("Make, model, year").performTextInput("Test vehicle")
        compose.onNodeWithText("Add", useUnmergedTree = true).performClick()
        waitFor("Work car")
        compose.onNodeWithText("Home").performClick()
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Add missed drive"))
        compose.onNodeWithText("Add missed drive").performClick()
        compose.onNodeWithText("Origin").performTextInput("Workshop")
        compose.onNodeWithText("Destination").performTextInput("Client")
        compose.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText("Distance in meters"))
        compose.onNodeWithText("Distance in meters").performTextInput("1609.344")
        compose.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText("Purpose (commuting, client visit…)"))
        compose.onNodeWithText("Purpose (commuting, client visit…)").performTextInput("Client visit")
        compose.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText("Work car"))
        compose.onNodeWithText("Work car").performClick()
        compose.onNodeWithText("Save").performClick()
        waitFor("Workshop → Client")
        compose.onNodeWithText("Business").performClick()
        compose.waitUntil(90_000) { Store(context).use { it.trips().singleOrNull()?.optString("classification") == "business" } }
        scenario!!.recreate()
        compose.onNodeWithText("Reports").performClick()
        waitFor("Business: 1.00 mi across 1 drives")
        Store(context).use { store ->
            val trip = store.trips().single()
            assertEquals(store.vehicles().single().getString("id"), trip.getString("vehicle_id"))
            assertTrue(store.csv().contains("Workshop"))
            assertEquals(1, JSONObject(store.backup()).getJSONArray("trips").length())
        }
        compose.onNodeWithText("Drives").performClick()
        waitFor("Workshop → Client")
        compose.onAllNodesWithText("Personal").onLast().performClick()
        compose.waitUntil(90_000) { Store(context).use { it.trips().single().getString("classification") == "personal" } }
    }

    @Test fun sqliteSessionRecoveryPausePrivacyAndAtomicCompletion() {
        val engine = TrackingEngine()
        val now = System.currentTimeMillis()
        var id = ""
        Store(context).use { store ->
            store.saveState(engine.start(Snapshot(), now, 1)); id = store.state().sessionId!!
            for (i in 0..5) store.record(Fix(utcMs = now + i * 10_000L, elapsedMs = 10_000L + i * 10_000L,
                lat = 0.0, lon = i * 0.000899320364, accuracy = 3.0, speed = 10.0), engine)
            assertEquals(500.0, store.state().distanceM, 0.01)
            store.saveState(engine.pause(store.state()))
            store.record(Fix(utcMs = now + 70_000, elapsedMs = 80_000, lat = 1.0, lon = 1.0, accuracy = 3.0), engine)
            assertEquals(6, store.route(id).length())
        }
        Store(context).use { store ->
            assertEquals(Phase.PAUSED, store.state().phase)
            store.saveState(engine.resume(store.state()))
            store.record(Fix(utcMs = now + 90_000, elapsedMs = 100_000, lat = 1.0, lon = 1.0, accuracy = 3.0), engine)
            assertEquals(500.0, store.state().distanceM, 0.01)
            store.transition(engine.finish(store.state()))
            assertNull(store.state().sessionId)
            val trip = store.trips().single()
            assertEquals(id, trip.getString("id"))
            assertEquals(500.0, tripDistance(trip).toDouble(), 0.01)
            assertEquals(1, trip.getInt("gap_count"))
            assertEquals(7, store.route(id).length())
            store.readableDatabase.rawQuery("SELECT count(*) FROM outbox", null).use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
        }
    }

    @Test fun keystoreTokenPersistsEncryptedAndCanBeRemoved() {
        val token = UUID.randomUUID().toString()
        TokenVault(context).save(token)
        assertEquals(token, TokenVault(context).get())
        assertFalse(context.getSharedPreferences("sync-vault", Context.MODE_PRIVATE).getString("token", "")!!.contains(token))
        TokenVault(context).clear()
        assertNull(TokenVault(context).get())
    }
    @Test fun nativeHttpsSyncReconnectPullAndConflict() {
        val args = InstrumentationRegistry.getArguments()
        val url = requireNotNull(args.getString("apiUrl")) { "Run with the isolated HTTPS API fixture" }
        val email = requireNotNull(args.getString("email"))
        val password = requireNotNull(args.getString("password"))
        Store(context).use { store ->
            val id = UUID.randomUUID().toString()
            val vehicle = UUID.randomUUID().toString()
            store.saveVehicle(JSONObject().put("id", vehicle).put("name", "Sync test car").put("details", "Synthetic"))
            store.saveTrip(JSONObject().put("id", id).put("source", "manual").put("started_at", "2026-12-12T10:00:00Z")
                .put("ended_at", "2026-12-12T10:10:00Z").put("timezone", "UTC").put("measured_m", "0")
                .put("estimated_m", "0").put("corrected_m", "1609.344").put("classification", "business")
                .put("provenance", "user").put("origin", "Office").put("destination", "Client")
                .put("vehicle_id", vehicle).put("rate", "0.725").put("version", 1).put("server_revision", 0))
            val sync = NativeSync(context, store)
            sync.connect(url, email, password, true); sync.sync()
            assertEquals(1, store.trips().single().getInt("server_revision"))
            assertTrue(store.meta("syncStatus")!!.startsWith("Up to date"))
            fun api(path: String, body: JSONObject): JSONObject {
                val c = java.net.URL(url + path).openConnection() as javax.net.ssl.HttpsURLConnection
                try {
                    c.connectTimeout = 20_000; c.readTimeout = 30_000; c.requestMethod = "POST"; c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json")
                    c.setRequestProperty("Authorization", "Bearer " + TokenVault(context).get())
                    c.outputStream.use { it.write(body.toString().toByteArray()) }
                    assertEquals(200, c.responseCode)
                    return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                } finally { c.disconnect() }
            }
            val payload = JSONObject(store.trips().single().toString()).apply { remove("server_revision"); remove("version"); put("origin", "Server edit") }
            api("/sync/push", JSONObject().put("operations", org.json.JSONArray().put(JSONObject().put("operation_id", UUID.randomUUID().toString())
                .put("kind", "trip").put("id", id).put("base_revision", 1).put("payload", payload))))
            store.updateTrip(id, JSONObject().put("origin", "Device edit"))
            try { sync.sync(); fail("Concurrent change must require review") } catch (expected: Exception) { assertTrue(expected.message!!.contains("conflict")) }
            assertTrue(store.meta("syncStatus")!!.startsWith("Sync paused"))
            val conflict = sync.conflicts().single()
            sync.resolve(conflict.first, true); sync.sync()
            assertEquals("Device edit", store.trips().single().getString("origin"))
            assertEquals(3, store.trips().single().getInt("server_revision"))
            val cutoff = store.meta("syncSince")
            sync.disconnect(); sync.connect(url, email, password, false)
            assertEquals("Reauthentication preserves the chosen history cutoff", cutoff, store.meta("syncSince"))
            sync.sync()
            assertTrue(sync.conflicts().isEmpty())
        }
    }

    @Test fun foregroundAutomaticRecorderUsesPlatformGpsAndHonorsPause() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        for (permission in listOf(android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION))
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
        launch()
        val manager = context.getSystemService(android.location.LocationManager::class.java)
        @Suppress("DEPRECATION")
        manager.addTestProvider(android.location.LocationManager.GPS_PROVIDER, false, false, false, false, true, true, true,
            android.location.Criteria.POWER_LOW, android.location.Criteria.ACCURACY_FINE)
        manager.setTestProviderEnabled(android.location.LocationManager.GPS_PROVIDER, true)
        fun action(value: String) { context.startForegroundService(android.content.Intent(context, RecorderService::class.java).setAction(value)) }
        fun fix(i: Int) {
            manager.setTestProviderLocation(android.location.LocationManager.GPS_PROVIDER, android.location.Location(android.location.LocationManager.GPS_PROVIDER).apply {
                latitude = 0.0; longitude = i * 0.000899320364; accuracy = 3f; speed = 10f; bearing = 90f
                time = System.currentTimeMillis(); elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
            })
        }
        fun await(check: () -> Boolean) {
            val until = android.os.SystemClock.elapsedRealtime() + 60_000
            while (!check()) { assertTrue("Recorder state timed out", android.os.SystemClock.elapsedRealtime() < until); Thread.sleep(200) }
        }
        try {
            action("ENABLE")
            await { Store(context).use { it.meta("enabled") == "true" } }
            android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("input keyevent 223")).use { it.readBytes() }
            await { !context.getSystemService(android.os.PowerManager::class.java).isInteractive }
            for (i in 0..9) { fix(i); Thread.sleep(6_000) }
            Store(context).use {
                assertNotNull("Multiple credible fixes must start an automatic drive", it.state().sessionId)
                assertFalse(it.state().manual)
                assertTrue("Platform GPS fallback must persist movement", it.state().distanceM > 100.0)
            }
            action("PAUSE")
            await { Store(context).use { it.state().phase == Phase.PAUSED } }
            val before = Store(context).use { it.state() }
            val count = Store(context).use { it.route(before.sessionId!!).length() }
            val lastReading = Store(context).use { it.meta("lastFixUtc") }
            fix(100); Thread.sleep(6_000)
            Store(context).use {
                assertEquals("Paused recorder must not retain location points", count, it.route(before.sessionId!!).length())
                assertEquals(before.distanceM, it.state().distanceM, 0.001)
                assertEquals("Paused callbacks must not update the last reading", lastReading, it.meta("lastFixUtc"))
            }
            action("FINISH")
            await { Store(context).use { it.trips().isNotEmpty() } }
            Store(context).use { assertEquals("Finishing a paused drive must keep collection paused", Phase.PAUSED, it.state().phase) }
            action("DISABLE")
            Store(context).use { assertEquals(before.distanceM, tripDistance(it.trips().single()).toDouble(), 0.001) }
        } finally {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("input keyevent 224")).use { it.readBytes() }
            android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("wm dismiss-keyguard")).use { it.readBytes() }
            context.stopService(android.content.Intent(context, RecorderService::class.java)); manager.removeTestProvider(android.location.LocationManager.GPS_PROVIDER)
        }
    }

    @Test fun offlineBusinessPdfHasValidPagesAndExactExpenseTotals() {
        val business = JSONObject().put("id", UUID.randomUUID().toString()).put("started_at", "2026-12-12T10:00:00Z")
            .put("classification", "business").put("measured_m", "1609.344").put("rate", "0.725")
            .put("parking_minor", 125).put("tolls_minor", 250).put("origin", "Office").put("destination", "Client")
        assertEquals(448L, LocalReports.minor(business))
        val trips = (1..50).map { JSONObject(business.toString()).put("id", UUID.randomUUID().toString()) }
        val bytes = LocalReports.pdf(trips + JSONObject(business.toString()).put("classification", "personal"), "December 2026")
        assertTrue(bytes.take(5).toByteArray().toString(Charsets.US_ASCII).startsWith("%PDF-"))
        val file = java.io.File.createTempFile("pdf-test-", ".pdf", context.cacheDir)
        try {
            file.writeBytes(bytes)
            android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                android.graphics.pdf.PdfRenderer(fd).use { renderer ->
                    assertTrue(renderer.pageCount >= 2)
                    renderer.openPage(0).use { page -> assertEquals(595, page.width); assertEquals(842, page.height) }
                }
            }
        } finally { file.delete() }
    }

    @Test fun backupRestoreIsValidatedAtomicAndIdempotent() {
        val engine = TrackingEngine(); val now = System.currentTimeMillis()
        val vehicle = UUID.randomUUID().toString()
        val backup = Store(context).use { store ->
            store.saveVehicle(JSONObject().put("id", vehicle).put("name", "Restore car"))
            store.saveState(engine.start(Snapshot(), now, 1))
            for (i in 0..1) store.record(Fix(utcMs = now + i * 10_000L, elapsedMs = 10_000L + i * 10_000L,
                lat = 0.0, lon = i * 0.000899320364, accuracy = 3.0, speed = 10.0), engine)
            store.transition(engine.finish(store.state()))
            store.updateTrip(store.trips().single().getString("id"), JSONObject().put("vehicle_id", vehicle).put("origin", "Original place"))
            JSONObject(store.backup())
        }
        context.deleteDatabase("mileage.db")
        Store(context).use { store ->
            assertEquals(Triple(1, 1, 2), store.restoreBackup(backup))
            assertEquals(Triple(0, 0, 0), store.restoreBackup(backup))
            val id = store.trips().single().getString("id")
            assertEquals(100.0, tripDistance(store.trips().single()).toDouble(), 0.01)
            store.updateTrip(id, JSONObject().put("origin", "Kept device edit"))
            store.restoreBackup(backup)
            assertEquals("Kept device edit", store.trips().single().getString("origin"))
            val bad = JSONObject(backup.toString())
            bad.getJSONArray("vehicles").put(JSONObject().put("id", UUID.randomUUID().toString()).put("name", "Must roll back"))
            bad.getJSONArray("trips").getJSONObject(0).put("vehicle_id", UUID.randomUUID().toString())
            try { store.restoreBackup(bad); fail("Unavailable vehicle must reject the whole restore") } catch (_: IllegalArgumentException) { }
            assertEquals(1, store.vehicles().size)
            assertEquals("Kept device edit", store.trips().single().getString("origin"))
            bad.put("version", 2)
            try { store.restoreBackup(bad); fail("Unknown backup version must be rejected") } catch (_: IllegalArgumentException) { }
            assertEquals(1, store.trips().size)
            assertEquals(2, store.route(id).length())
        }
    }

}
