package luls.mileage

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** A one-time, resumable setup; declining permissions always leaves manual entry available. */
@Composable internal fun RecordingSetup(
    precise: Boolean, activity: Boolean, notifications: Boolean, background: Boolean,
    skipped: Set<String>, error: String?, request: (String) -> Unit,
    skip: (String) -> Unit, manual: () -> Unit, start: () -> Unit
) {
    val step = when {
        !precise -> "location"
        !activity && "activity" !in skipped -> "activity"
        !notifications && "notifications" !in skipped -> "notifications"
        !background && "background" !in skipped -> "background"
        else -> "ready"
    }
    val number = listOf("location", "activity", "notifications", "background", "ready").indexOf(step)
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("LULS Mileage", style = MaterialTheme.typography.titleMedium)
            Text("Let’s set up your mileage log", style = MaterialTheme.typography.headlineLarge)
            Text("Allow the permissions you want, then start recording. Your drives stay on this phone. Export a PDF when you want to share a report.")
            LinearProgressIndicator(progress = { (number + 1) / 5f }, modifier = Modifier.fillMaxWidth())
            Text("Step ${number + 1} of 5", style = MaterialTheme.typography.labelLarge)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(when (step) {
                        "location" -> "Allow precise location"
                        "activity" -> "Detect when you drive"
                        "notifications" -> "See your recording status"
                        "background" -> "Allow location in the background"
                        else -> "Ready to record"
                    }, style = MaterialTheme.typography.titleLarge)
                    Text(when (step) {
                        "location" -> "Location measures your trips. In Android’s prompt, choose Precise and allow location while using the app. If the prompt no longer appears, the button opens app settings."
                        "activity" -> "Allow physical activity to help recognise when you are in a vehicle. You can skip this and use GPS alone."
                        "notifications" -> "Allow notifications to see when recording is running and pause it from your notification panel."
                        "background" -> "For background location access, open Location and choose Allow all the time. Return here to continue. You can also continue with while-in-use access."
                        else -> "Tap Start automatic recording before your next drive. The app will look for movement and save detected drives for you to review."
                    })
                    if (step == "ready") {
                        Text("Precise location: allowed\nActivity detection: ${if (activity) "allowed" else "skipped"}\nStatus notifications: ${if (notifications) "allowed" else "skipped"}\nBackground location: ${if (background) "allowed" else "while in use"}")
                        Button(onClick = start, modifier = Modifier.fillMaxWidth()) { Text("Start automatic recording") }
                    } else {
                        Button(onClick = { request(step) }, modifier = Modifier.fillMaxWidth()) {
                            Text(when (step) { "location" -> "Allow location"; "activity" -> "Allow physical activity"; "notifications" -> "Allow notifications"; else -> "Open location settings" })
                        }
                        if (step != "location") TextButton(onClick = { skip(step) }) {
                            Text(if (step == "background") "Continue with while-in-use access" else "Skip for now")
                        }
                    }
                }
            }
            if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = manual, modifier = Modifier.fillMaxWidth()) { Text("Use manual entry instead") }
            Text("You can change this later in Settings. Recording uses a visible Android location service. Keep location switched on and review your first drive before relying on it.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
