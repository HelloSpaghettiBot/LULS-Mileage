package luls.mileage

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import luls.mileage.core.Reporting
import luls.mileage.core.Phase
import org.json.JSONObject
import java.math.BigDecimal
import java.time.*
import java.util.UUID

class MainActivity : ComponentActivity() {
    private lateinit var store: Store
    private var backupPreview by mutableStateOf<JSONObject?>(null)
    private var backupError by mutableStateOf<String?>(null)
    private val importBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) CoroutineScope(Dispatchers.IO).launch {
            try {
                val input = contentResolver.openInputStream(uri) ?: error("Backup file unavailable")
                val bytes = input.use { stream ->
                    java.io.ByteArrayOutputStream().use { buffer ->
                        val chunk = ByteArray(8192)
                        while (true) { val n = stream.read(chunk); if (n < 0) break; require(buffer.size().toLong() + n <= 64L * 1024 * 1024) { "Backup import limit is 64 MiB per file" }; buffer.write(chunk, 0, n) }
                        buffer.toByteArray()
                    }
                }
                val data = Backups.validate(JSONObject(bytes.toString(Charsets.UTF_8)))
                withContext(Dispatchers.Main) { backupError = null; backupPreview = data }
            } catch (e: Exception) { withContext(Dispatchers.Main) { backupError = e.message ?: "Backup could not be read" } }
        }
    }
    private var pendingExport: java.io.File? = null
    private fun prepareExport(bytes: ByteArray) {
        val folder = java.io.File(cacheDir, "exports").apply { mkdirs() }
        pendingExport?.delete()
        pendingExport = java.io.File.createTempFile("report-", ".tmp", folder).apply { writeBytes(bytes) }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("setupVisible", setupVisible)
        outState.putString("pendingExport", pendingExport?.absolutePath); super.onSaveInstanceState(outState)
    }
    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val file = pendingExport; pendingExport = null
        if (file != null) CoroutineScope(Dispatchers.IO).launch {
            try {
                if (uri != null) {
                    val output = contentResolver.openOutputStream(uri) ?: error("Destination unavailable")
                    output.use { stream -> file.inputStream().use { it.copyTo(stream) } }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { android.widget.Toast.makeText(applicationContext, "Export failed: ${e.message}", android.widget.Toast.LENGTH_LONG).show() }
            } finally { file.delete() }
        }
    }
    private val setupPrefs by lazy { getSharedPreferences("recording-setup", MODE_PRIVATE) }
    private var setupVisible by mutableStateOf(false)
    private var showSignIn by mutableStateOf(false)
    private var permissionRevision by mutableIntStateOf(0)
    private var setupError by mutableStateOf<String?>(null)
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissionRevision++ }
    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    private fun requestSetupPermission(step: String) {
        try {
            when (step) {
                "location" -> {
                    val attempts = setupPrefs.getInt("locationRequests", 0)
                    if (attempts >= 2 && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    } else {
                        setupPrefs.edit().putInt("locationRequests", attempts + 1).apply()
                        permissions.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                    }
                }
                "activity" -> permissions.launch(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION))
                "notifications" -> if (Build.VERSION.SDK_INT >= 33) permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                "background" -> if (Build.VERSION.SDK_INT == 29) permissions.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
                    else startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        } catch (e: Exception) { setupError = e.message ?: "Could not open permission settings." }
    }
    override fun onResume() { super.onResume(); permissionRevision++ }
    private fun finishSetup(startRecording: Boolean) {
        try {
            if (startRecording) {
                require(granted(Manifest.permission.ACCESS_FINE_LOCATION)) { "Allow precise location to record drives." }
                store.putMeta("consent", Instant.now().toString())
                record("ENABLE")
            }
            setupPrefs.edit().putBoolean("completed", true).apply()
            setupVisible = false; setupError = null
            if (TokenVault(this).get() == null) showSignIn = true
        } catch (e: Exception) { setupError = e.message ?: "Recording could not start." }
    }
    private fun openRecordingSetup() {
        setupPrefs.edit().remove("skip-activity").remove("skip-notifications").remove("skip-background").apply()
        setupError = null; setupVisible = true; permissionRevision++
    }
    private fun record(action: String) {
        startForegroundService(Intent(this, RecorderService::class.java).setAction(action))
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); store = Store(this)
        AutoSync.schedule(this); AutoSync.enqueue(this)
        setupVisible = savedInstanceState?.getBoolean("setupVisible") ?: !setupPrefs.getBoolean("completed", false)
        savedInstanceState?.getString("pendingExport")?.let { path ->
            val file = java.io.File(path)
            if (file.parentFile?.canonicalFile == java.io.File(cacheDir, "exports").canonicalFile && file.isFile) pendingExport = file
        }
        setContent { MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme(primary = Color(0xFF83D5C2)) else lightColorScheme(primary = Color(0xFF006B59))) { App() } }
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable private fun App() {
        // Re-check after a permission dialog or a return from Android Settings.
        val currentPermissions = remember(permissionRevision) { listOf(
            granted(Manifest.permission.ACCESS_FINE_LOCATION), granted(Manifest.permission.ACTIVITY_RECOGNITION),
            Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS), granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        ) }
        if (setupVisible) {
            LaunchedEffect(Unit) {
                if (!granted(Manifest.permission.ACCESS_FINE_LOCATION) && setupPrefs.getInt("locationRequests", 0) == 0)
                    requestSetupPermission("location")
            }
            RecordingSetup(
                precise = currentPermissions[0],
                activity = currentPermissions[1],
                notifications = currentPermissions[2],
                background = currentPermissions[3],
                skipped = listOf("activity", "notifications", "background").filter { setupPrefs.getBoolean("skip-$it", false) }.toSet(),
                error = setupError,
                request = ::requestSetupPermission,
                skip = { setupPrefs.edit().putBoolean("skip-$it", true).apply(); permissionRevision++ },
                manual = { finishSetup(false) }, start = { finishSetup(true) }
            )
            return
        }
        var screen by remember { mutableStateOf("Home") }
        var trips by remember { mutableStateOf(emptyList<JSONObject>()) }
        var vehicles by remember { mutableStateOf(emptyList<JSONObject>()) }
        var phase by remember { mutableStateOf("IDLE") }
        var liveDistance by remember { mutableStateOf(0.0) }
        var recorderEnabled by remember { mutableStateOf(store.meta("enabled") == "true") }
        var health by remember { mutableStateOf("") }
        var lastFix by remember { mutableStateOf("No reading yet") }
        var editor by remember { mutableStateOf<JSONObject?>(null) }
        var showEditor by remember { mutableStateOf(false) }
        var showPlanner by remember { mutableStateOf(false) }
        var vehicleDialog by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var undo by remember { mutableStateOf<Pair<String, String>?>(null) }
        var filter by remember { mutableStateOf("all") }
        var query by remember { mutableStateOf("") }
        var reportFrom by remember { mutableStateOf("") }
        var reportThrough by remember { mutableStateOf("") }
        var rate by remember { mutableStateOf(store.meta("rate") ?: "0") }
        var apiUrl by remember { mutableStateOf(store.meta("apiUrl") ?: LiveServer.API) }
        var connected by remember { mutableStateOf(TokenVault(this).get() != null) }
        var email by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var syncStatus by remember { mutableStateOf(store.meta("syncStatus") ?: "Not connected. Recording works fully offline.") }
        var syncConflicts by remember { mutableStateOf(emptyList<Pair<String, JSONObject>>()) }
        var syncBusy by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        fun task(block: suspend () -> Unit) { scope.launch { try { block() } catch (e: Exception) { error = e.message ?: "Action failed" } } }
        fun syncTask(block: suspend () -> Unit) {
            if (syncBusy) return
            syncBusy = true
            scope.launch { try { block() } catch (e: Exception) { error = e.message ?: "Sync failed" } finally { syncBusy = false } }
        }
        LaunchedEffect(Unit) {
            while (true) {
                withContext(Dispatchers.IO) {
                    trips = store.trips(); vehicles = store.vehicles(); val s = store.state()
                    phase = s.phase.name; liveDistance = s.distanceM; recorderEnabled = store.meta("enabled") == "true"; health = store.meta("health") ?: "Recording is off. Enable only on your own device."
                    lastFix = store.meta("lastFixUtc")?.toLongOrNull()?.let { Instant.ofEpochMilli(it).toString() } ?: "No reading yet"
                    syncStatus = store.meta("syncStatus") ?: "Sign in to sync with your dashboard."
                    connected = TokenVault(this@MainActivity).get() != null
                    syncConflicts = NativeSync(this@MainActivity, store).conflicts()
                }; delay(1500)
            }
        }
        LaunchedEffect(Unit) {
            while (true) {
                if (AutoSync.enabled(this@MainActivity)) withContext(Dispatchers.IO) {
                    runCatching { NativeSync(this@MainActivity, store).sync() }
                }
                delay(30_000)
            }
        }
        val visible = trips.filter { !it.optBoolean("deleted") }
        val fromDate = runCatching { reportFrom.takeIf { it.isNotBlank() }?.let(LocalDate::parse) }
        val throughDate = runCatching { reportThrough.takeIf { it.isNotBlank() }?.let(LocalDate::parse) }
        val reportValid = fromDate.isSuccess && throughDate.isSuccess && !(fromDate.getOrNull() != null && throughDate.getOrNull() != null && fromDate.getOrNull()!! > throughDate.getOrNull()!!)
        val business = visible.filter {
            val day = Instant.parse(it.getString("started_at")).atZone(ZoneId.systemDefault()).toLocalDate()
            it.getString("classification") == "business" && (fromDate.getOrNull()?.let { start -> day >= start } ?: true) &&
                (throughDate.getOrNull()?.let { end -> day <= end } ?: true)
        }
        fun distance(t: JSONObject) = tripDistance(t).toDouble()
        fun classify(t: JSONObject, type: String) = task {
            val id = t.getString("id"); undo = id to t.getString("classification")
            withContext(Dispatchers.IO) { store.updateTrip(id, JSONObject().put("classification", type).put("provenance", "user")) }
        }
        Scaffold(topBar = { TopAppBar(title = { Text(getString(R.string.app_name)) }) },
            bottomBar = { NavigationBar { for (name in listOf("Home", "Drives", "Reports", "Vehicles", "Settings"))
                NavigationBarItem(selected = screen == name, onClick = { screen = name }, icon = { Text(when (name) { "Home" -> "⌂"; "Drives" -> "↗"; "Reports" -> "▤"; "Vehicles" -> "◇"; else -> "⚙" }) }, label = { Text(name) }) } }
        ) { padding ->
            LazyColumn(modifier = Modifier.padding(padding).fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item { Spacer(Modifier.height(4.dp)); Text(screen, style = MaterialTheme.typography.headlineLarge) }
                if (error != null) item { Card { Column(Modifier.padding(16.dp)) { Text(error!!); TextButton(onClick = { error = null }) { Text("Dismiss") } } } }
                if (undo != null) item { TextButton(onClick = { val u = undo!!; task { withContext(Dispatchers.IO) { store.updateTrip(u.first, JSONObject().put("classification", u.second).put("provenance", "user")) }; undo = null } }) { Text("Undo classification") } }
                when (screen) {
                    "Home" -> {
                        item { Text("Your miles. Your record.", style = MaterialTheme.typography.titleLarge) }
                        item { Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (connected) "Signed in · ${store.meta("syncUsername") ?: "Your account"}" else "Sign in to your mileage account", style = MaterialTheme.typography.titleLarge)
                            Text(if (connected) syncStatus else "Save drives to your dashboard and share business reports with your company.")
                            if (!connected) Button(onClick = { error = null; showSignIn = true }) { Text("Sign in") }
                            else Button(enabled = !syncBusy, onClick = { syncTask { withContext(Dispatchers.IO) { NativeSync(this@MainActivity, store).sync() } } }) { Text("Sync now") }
                            TextButton(onClick = { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(LiveServer.DASHBOARD))) }) { Text("Open web dashboard") }
                        } } }

                        val month = YearMonth.now()
                        val monthTrips = visible.filter { YearMonth.from(Instant.parse(it.getString("started_at")).atZone(ZoneId.systemDefault())) == month }
                        item { Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(20.dp)) {
                            Text("THIS MONTH · $month"); Text("%.1f mi".format(monthTrips.sumOf(::distance) / 1609.344), style = MaterialTheme.typography.displayMedium)
                            Text("${monthTrips.size} drives · ${monthTrips.count { it.getString("classification") == "unclassified" }} to review")
                            Text("Business: %.1f mi · Personal: %.1f mi".format(monthTrips.filter { it.getString("classification") == "business" }.sumOf(::distance) / 1609.344, monthTrips.filter { it.getString("classification") == "personal" }.sumOf(::distance) / 1609.344))
                        } } }
                        item { Card { Column(Modifier.padding(16.dp)) { Text("RECORDER · ${phase.replace('_', ' ')}"); Text("%.2f mi in current session".format(liveDistance / 1609.344)); Text(health)
                            if (!recorderEnabled || !granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
                                Button(onClick = { openRecordingSetup() }) { Text("Set up recording") }
                                Text("A quick setup will help you allow location and start recording.")
                            } else {
                                if (phase == "PAUSED") Button(onClick = { task { record("RESUME") } }) { Text("Resume") }
                                else OutlinedButton(onClick = { task { record("PAUSE") } }) { Text("Pause") }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { task { record("MANUAL") } }) { Text("Start manual GPS") }
                                    TextButton(onClick = { task { record("FINISH") } }) { Text("Finish trip") }
                                }
                            }
                        } } }
                        item { Button(onClick = { if (connected) showPlanner = true else showSignIn = true }) { Text("Calculate road mileage") }; Button(onClick = { editor = null; showEditor = true }) { Text("Add missed drive") }; Text("Review queue", style = MaterialTheme.typography.titleLarge) }
                        items(visible.filter { it.getString("classification") == "unclassified" }.take(20), key = { it.getString("id") }) { trip ->
                            TripCard(trip, { editor = trip; showEditor = true }, { classify(trip, it) })
                        }
                        if (visible.none { it.getString("classification") == "unclassified" }) item { Text("All caught up. New drives will appear here.") }
                    }
                    "Drives" -> {
                        item { OutlinedTextField(query, { query = it }, label = { Text("Search places, purpose, notes") }, modifier = Modifier.fillMaxWidth())
                            Row(Modifier.horizontalScroll(rememberScrollState())) { for (f in listOf("all", "business", "personal", "unclassified")) TextButton(onClick = { filter = f }) { Text(f.replaceFirstChar { it.uppercase() }) } }
                            Button(onClick = { if (connected) showPlanner = true else showSignIn = true }) { Text("Calculate road mileage") }
                            Button(onClick = { editor = null; showEditor = true }) { Text("Add drive") }
                        }
                        val result = visible.filter { (filter == "all" || it.getString("classification") == filter) && (query.isBlank() || listOf("origin", "destination", "purpose", "notes").any { key -> it.optString(key).contains(query, true) }) }
                        items(result, key = { it.getString("id") }) { trip -> TripCard(trip, { editor = trip; showEditor = true }, { classify(trip, it) }) }
                        if (result.isEmpty()) item { Text("No drives match this view.") }
                    }
                    "Reports" -> {
                        item { Text("Business report", style = MaterialTheme.typography.titleLarge)
                            OutlinedTextField(reportFrom, { reportFrom = it }, label = { Text("From (YYYY-MM-DD, optional)") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(reportThrough, { reportThrough = it }, label = { Text("Through (YYYY-MM-DD, optional)") }, modifier = Modifier.fillMaxWidth())
                            if (!reportValid) Text("Enter valid dates with the end on or after the start.", color = MaterialTheme.colorScheme.error)
                            Text("Business: %.2f mi across %d drives".format(business.sumOf(::distance) / 1609.344, business.size))
                            val cents = business.sumOf(LocalReports::minor)
                            Text("Reimbursement estimate: $%.2f".format(cents / 100.0)); Text("Custom employer rates only. Classification does not establish tax eligibility.")
                            Button(enabled = reportValid && business.isNotEmpty(), onClick = { task { withContext(Dispatchers.IO) { prepareExport(store.csv(business).toByteArray()) }; exportFile.launch("luls-mileage-business.csv") } }) { Text("Export business CSV") }
                            OutlinedButton(enabled = reportValid && business.isNotEmpty(), onClick = { task {
                                withContext(Dispatchers.IO) { prepareExport(LocalReports.pdf(business, "${reportFrom.ifBlank { "Start of history" }} through ${reportThrough.ifBlank { "latest" }} · ${ZoneId.systemDefault()}")) }
                                exportFile.launch("luls-mileage-business.pdf")
                            } }) { Text("Export business PDF") }
                            OutlinedButton(onClick = { task { withContext(Dispatchers.IO) { prepareExport(store.backup().toByteArray()) }; exportFile.launch("luls-mileage-backup.json") } }) { Text("Export JSON backup") }
                            OutlinedButton(onClick = { importBackup.launch(arrayOf("application/json", "application/octet-stream")) }) { Text("Restore JSON backup") }
                            backupError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            Text("Business CSV and PDF include the period shown and exclude personal drives, private notes and raw coordinates. JSON backup includes all local history and recorded routes; protect that file.")
                        }
                    }
                    "Vehicles" -> {
                        item { Button(onClick = { vehicleDialog = true }) { Text("Add vehicle") } }
                        items(vehicles, key = { it.getString("id") }) { v -> Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)) { Text(v.getString("name"), style = MaterialTheme.typography.titleLarge); Text(v.optString("details")); Text(if (v.optBoolean("archived")) "Archived" else "Available")
                            TextButton(onClick = { task { withContext(Dispatchers.IO) { store.saveVehicle(v.put("archived", !v.optBoolean("archived"))) } } }) { Text(if (v.optBoolean("archived")) "Restore" else "Archive") }
                        } } }
                        if (vehicles.isEmpty()) item { Text("Add your first vehicle. Archived vehicles retain their history.") }
                    }
                    "Settings" -> {
                        item { Text("Automatic recording", style = MaterialTheme.typography.titleLarge)
                            Text("Location is saved on your phone. Set up permissions and turn on recording in a few steps.")
                            Button(onClick = { openRecordingSetup() }) { Text("Set up recording") }
                            OutlinedButton(onClick = { task { record("DISABLE") } }) { Text("Disable recorder") }
                        }
                        item { Text("Tracking diagnostics", style = MaterialTheme.typography.titleLarge); Text(health); Text("Last received location: $lastFix\nLast persisted state: $phase")
                            Text("Precise permission: ${checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED}")
                            Text("Battery exemption: ${getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)}")
                            Text("A persisted state does not prove GPS is currently active. Force-stop and revoked permissions prevent recording. Passenger journeys can be detected as drives.")
                            TextButton(onClick = { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) { Text("Open battery settings") }
                        }
                        item { Text("Employer reimbursement", style = MaterialTheme.typography.titleLarge)
                            OutlinedTextField(rate, { rate = it }, label = { Text("USD per mile for future trips") })
                            Button(onClick = { task { val value = BigDecimal(rate); require(value >= BigDecimal.ZERO && value <= BigDecimal("100") && value.scale() <= 4) { "Enter a rate between 0 and 100 with up to four decimal places." }; store.putMeta("rate", value.toPlainString()) } }) { Text("Save rate") }
                            Text("LULS Mileage 0.1.1 · Local recordings work without an account.")
                        }
                        item { Text("Account synchronization", style = MaterialTheme.typography.titleLarge)
                            Button(onClick = { error = null; showSignIn = true }) { Text(if (connected) "Sign in again" else "Sign in") }
                            Text(syncStatus)
                            Text("Connect the mileage owner's account. Sync sends the history you select and its GPS routes to your server. Your manager can access only business reports you explicitly submit in the browser. Automatic sync is optional on the sign-in screen. Otherwise, tap Sync now.")
                            OutlinedTextField(apiUrl, { apiUrl = it }, label = { Text("HTTPS API URL ending in /api/v1") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(email, { email = it }, label = { Text("Username or email") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(password, { password = it }, label = { Text("Password (not saved)") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                            Button(enabled = !syncBusy, onClick = { syncTask { withContext(Dispatchers.IO) { NativeSync(this@MainActivity, store).connect(apiUrl, email, password, true) }; password = "" } }) { Text("Connect · upload existing history") }
                            OutlinedButton(enabled = !syncBusy, onClick = { syncTask { withContext(Dispatchers.IO) { NativeSync(this@MainActivity, store).connect(apiUrl, email, password, false) }; password = "" } }) { Text("Connect · future drives only") }
                            Button(enabled = !syncBusy, onClick = { syncTask { withContext(Dispatchers.IO) { NativeSync(this@MainActivity, store).sync() } } }) { Text("Sync now") }
                            TextButton(enabled = !syncBusy, onClick = { syncTask { withContext(Dispatchers.IO) { NativeSync(this@MainActivity, store).disconnect() } } }) { Text("Disconnect on this device") }
                        }
                        items(syncConflicts, key = { it.first }) { (key, _) -> Card { Column(Modifier.padding(12.dp)) {
                            Text("Sync conflict: ${key.removePrefix("conflict:")}")
                            TextButton(enabled = !syncBusy, onClick = { syncTask { withContext(Dispatchers.IO) { NativeSync(this@MainActivity, store).resolve(key, true) } } }) { Text("Keep device edit") }
                            TextButton(enabled = !syncBusy, onClick = { syncTask { withContext(Dispatchers.IO) { NativeSync(this@MainActivity, store).resolve(key, false) } } }) { Text("Use server version") }
                        } } }
                        if (trips.any { it.optBoolean("deleted") }) {
                            item { Text("Recently deleted", style = MaterialTheme.typography.titleLarge) }
                            items(trips.filter { it.optBoolean("deleted") }) { t -> TextButton(onClick = { task { store.updateTrip(t.getString("id"), JSONObject().put("deleted", false)) } }) { Text("Restore ${t.getString("started_at")}") } }
                        }
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
        if (showSignIn) SignInDialog(syncBusy, error, { showSignIn = false; error = null }) { username, secret, history, automatic ->
            syncTask {
                withContext(Dispatchers.IO) { NativeSync(this@MainActivity, store).connect(LiveServer.API, username, secret, history) }
                if (automatic) AutoSync.enable(this@MainActivity) else AutoSync.disable(this@MainActivity)
                connected = true; showSignIn = false; error = null
            }
        }
        backupPreview?.let { data -> AlertDialog(onDismissRequest = { backupPreview = null }, title = { Text("Restore local backup?") }, text = {
            Text("${data.getJSONArray("trips").length()} drives and ${data.getJSONArray("vehicles").length()} vehicles in this file, including any personal history and GPS routes. Missing records will be added. Existing drives and vehicles are retained. Account credentials and recorder state stay on this device. Import limit: 64 MiB per file.")
        }, confirmButton = { TextButton(onClick = { backupPreview = null; task { withContext(Dispatchers.IO) { store.restoreBackup(data) } } }) { Text("Restore missing records") } },
            dismissButton = { TextButton(onClick = { backupPreview = null }) { Text("Cancel") } }) }
        if (showPlanner) RoutePlanner(store, vehicles, close = { showPlanner = false }, save = { showPlanner = false })
        if (showEditor) TripEditor(editor, vehicles, onDismiss = { showEditor = false }) { t -> task {
            withContext(Dispatchers.IO) { store.saveTrip(t) }; showEditor = false
        } }
        if (vehicleDialog) VehicleEditor({ vehicleDialog = false }) { name, details -> task {
            withContext(Dispatchers.IO) { store.saveVehicle(JSONObject().put("id", UUID.randomUUID().toString()).put("name", name).put("details", details)) }; vehicleDialog = false
        } }
    }
    @Composable private fun TripCard(trip: JSONObject, open: () -> Unit, classify: (String) -> Unit) {
        Card(Modifier.fillMaxWidth().clickable(onClick = open)) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(trip.getString("started_at").take(16).replace('T', ' '), style = MaterialTheme.typography.labelLarge)
            Text("${trip.optString("origin").ifBlank { "Recorded start" }} → ${trip.optString("destination").ifBlank { "Recorded end" }}", style = MaterialTheme.typography.titleMedium)
            Text("%.2f mi · %s".format(tripDistance(trip).toDouble() / 1609.344, trip.getString("classification")))
            Text(trip.optString("source").replace('_', ' '), style = MaterialTheme.typography.labelSmall)
            if (trip.optInt("gap_count") > 0) Text("GPS coverage gaps: ${trip.getInt("gap_count")}. Mileage excludes missing sections.")
            Row { TextButton(onClick = { classify("business") }) { Text("Business") }; TextButton(onClick = { classify("personal") }) { Text("Personal") } }
        } }
    }
    @Composable private fun TripEditor(existing: JSONObject?, vehicles: List<JSONObject>, onDismiss: () -> Unit, save: (JSONObject) -> Unit) {
        var origin by remember { mutableStateOf(existing?.optString("origin") ?: "") }
        var destination by remember { mutableStateOf(existing?.optString("destination") ?: "") }
        var purpose by remember { mutableStateOf(existing?.optString("purpose") ?: "") }
        var notes by remember { mutableStateOf(existing?.optString("notes") ?: "") }
        var meters by remember { mutableStateOf(existing?.let(::tripDistance) ?: "") }
        var date by remember { mutableStateOf(existing?.getString("started_at") ?: Instant.now().toString()) }
        var vehicle by remember { mutableStateOf(existing?.optString("vehicle_id") ?: "") }
        var error by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = onDismiss, title = { Text(if (existing == null) "Add missed drive" else "Drive details") }, text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text("Distances are stored in meters. Original GPS mileage remains unchanged when corrected.") }
                item { OutlinedTextField(origin, { origin = it }, label = { Text("Origin") }) }
                item { OutlinedTextField(destination, { destination = it }, label = { Text("Destination") }) }
                item { OutlinedTextField(date, { date = it }, label = { Text("Start (ISO UTC timestamp)") }) }
                item { OutlinedTextField(meters, { meters = it }, label = { Text("Distance in meters") }) }
                item { OutlinedTextField(purpose, { purpose = it }, label = { Text("Purpose (commuting, client visit…)") }) }
                item { OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }) }
                item { Text("Vehicle: ${vehicles.firstOrNull { it.getString("id") == vehicle }?.getString("name") ?: "Unassigned"}") }
                item { TextButton(onClick = { vehicle = "" }) { Text("Clear vehicle assignment") } }
                items(vehicles.filter { !it.optBoolean("archived") }) { v -> TextButton(onClick = { vehicle = v.getString("id") }) { Text(v.getString("name")) } }
                if (existing != null) {
                    item { Text("Original: ${existing.getString("measured_m")} m · ${existing.optString("source")}") }
                    item { RoutePreview(existing) }
                    item { TextButton(onClick = { save(JSONObject(existing.toString()).put("deleted", true).put("version", existing.optInt("version") + 1)) }) { Text("Move to deleted") } }
                }
                if (error.isNotBlank()) item { Text(error, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = { TextButton(onClick = {
            try {
                val value = BigDecimal(meters); require(value >= BigDecimal.ZERO && value <= BigDecimal("100000000") && value.scale() <= 6) { "Distance must be nonnegative with up to six decimal places" }
                val start = Instant.parse(date)
                val t = existing?.let { JSONObject(it.toString()) } ?: JSONObject().put("id", UUID.randomUUID().toString())
                    .put("source", "manual").put("measured_m", "0").put("estimated_m", "0").put("classification", "unclassified")
                    .put("provenance", "user").put("timezone", ZoneId.systemDefault().id).put("server_revision", 0)
                    .put("rate", store.meta("rate") ?: "0").put("deleted", false).put("ended_at", start.toString())
                if (existing != null) {
                    val duration = Duration.between(Instant.parse(existing.getString("started_at")), Instant.parse(existing.getString("ended_at")))
                    t.put("ended_at", start.plus(duration).toString())
                }
                t.put("started_at", start.toString()).put("origin", origin).put("destination", destination).put("purpose", purpose)
                    .put("notes", notes).put("corrected_m", value.toPlainString()).put("version", (existing?.optInt("version") ?: 0) + 1)
                t.remove("vehicle_id"); if (vehicle.isNotBlank()) t.put("vehicle_id", vehicle)
                save(t)
            } catch (e: Exception) { error = e.message ?: "Check the entered values" }
        }) { Text("Save") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
    }
    @Composable private fun RoutePreview(trip: JSONObject) {
        val id = trip.getString("id")
        var showMap by remember(id) { mutableStateOf(false) }
        trip.optJSONObject("planned_route")?.let { plan ->
            Text(if (plan.optBoolean("round_trip")) "Saved round-trip road estimate" else "Saved one-way road estimate")
            Text("Estimated route · ${plan.optString("provider")}")
            if (showMap) OpenRouteMap(org.json.JSONArray().put(plan.getJSONArray("geometry")), estimated = true)
            else TextButton(onClick = { showMap = true }) { Text("Show route map") }
            Text("Opening the map loads visible-area OpenStreetMap tiles.", style = MaterialTheme.typography.bodySmall)
            return
        }
        var points by remember(id) { mutableStateOf(emptyList<JSONObject>()) }
        LaunchedEffect(id) { withContext(Dispatchers.IO) { val a = store.route(id); points = (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optBoolean("accepted") } } }
        if (points.size < 2) { Text("No recorded route for this drive."); return }
        val minX = points.minOf { it.getDouble("lon") }; val maxX = points.maxOf { it.getDouble("lon") }
        val minY = points.minOf { it.getDouble("lat") }; val maxY = points.maxOf { it.getDouble("lat") }
        Canvas(Modifier.fillMaxWidth().height(160.dp)) {
            fun xy(p: JSONObject) = Offset(((p.getDouble("lon") - minX) / (maxX - minX).coerceAtLeast(0.0001) * size.width).toFloat(),
                (size.height - (p.getDouble("lat") - minY) / (maxY - minY).coerceAtLeast(0.0001) * size.height).toFloat())
            for ((a, b) in points.zipWithNext()) {
                val flags = b.getJSONArray("flags").toString()
                if (!flags.contains("coverage_gap") && !flags.contains("recovered_without_bridge")) drawLine(Color(0xFF00856A), xy(a), xy(b), 5f)
            }
        }
        Text("Local route preview · GPS gaps are left unconnected")
        if (showMap) {
            val segments = org.json.JSONArray(); var segment = org.json.JSONArray()
            for (point in points) {
                val flags = point.getJSONArray("flags").toString()
                if (segment.length() > 0 && (flags.contains("coverage_gap") || flags.contains("recovered_without_bridge"))) { segments.put(segment); segment = org.json.JSONArray() }
                segment.put(org.json.JSONArray().put(point.getDouble("lon")).put(point.getDouble("lat")))
            }
            if (segment.length() > 0) segments.put(segment)
            OpenRouteMap(segments, estimated = false)
        } else TextButton(onClick = { showMap = true }) { Text("Show route map") }
        Text("Opening the map loads visible-area OpenStreetMap tiles. Your recorded GPS is not sent to the route calculator.", style = MaterialTheme.typography.bodySmall)
    }
    @Composable private fun VehicleEditor(dismiss: () -> Unit, save: (String, String) -> Unit) {
        var name by remember { mutableStateOf("") }; var details by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = dismiss, title = { Text("Add vehicle") }, text = { Column {
            OutlinedTextField(name, { name = it }, label = { Text("Nickname") }); OutlinedTextField(details, { details = it }, label = { Text("Make, model, year") })
        } }, confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { save(name.trim(), details) }) { Text("Add") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
    }
}
