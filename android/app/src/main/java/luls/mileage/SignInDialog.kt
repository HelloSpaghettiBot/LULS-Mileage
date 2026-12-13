package luls.mileage

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable internal fun SignInDialog(busy: Boolean, error: String?, close: () -> Unit, submit: (String, String, Boolean, Boolean) -> Unit) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var history by remember { mutableStateOf(false) }
    var automatic by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text("Sign in to LULS Mileage") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Use your mileage user account. No password is saved on this phone.")
            OutlinedTextField(username, { username = it }, label = { Text("Username or email") }, singleLine = true, enabled = !busy)
            OutlinedTextField(password, { password = it }, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy)
            Row { Checkbox(checked = history, onCheckedChange = { history = it }, enabled = !busy); Text("Include existing drives and their GPS routes when syncing") }
            Row { Checkbox(checked = automatic, onCheckedChange = { automatic = it }, enabled = !busy); Text("Automatically sync future drives and their GPS routes to my dashboard") }
            Text("Leave both off to sign in without uploading. Sync now sends new drives when you choose. When you sync, business drives are shared with your company automatically. Personal drives, private notes and GPS routes remain private.")
            if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { Button(enabled = !busy && username.isNotBlank() && password.isNotEmpty(), onClick = { submit(username.trim(), password, history, automatic) }) { Text(if (busy) "Signing in…" else "Sign in") } },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text("Not now") } })
}
