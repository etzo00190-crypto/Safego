package de.safego.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.concurrent.Executors

@Composable
fun AccountRegistrationSection(activity: MainActivity) {
    val prefs = activity.getSharedPreferences("safego_settings", android.content.Context.MODE_PRIVATE)
    var email by remember { mutableStateOf(prefs.getString("family_email", "") ?: "") }
    var password by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var accountCreated by remember {
        mutableStateOf(
            prefs.getBoolean("account_created", false) ||
                !SafeGoTokenStore.get(activity, "supabase_access_token").isNullOrBlank() ||
                !SafeGoTokenStore.get(activity, "supabase_refresh_token").isNullOrBlank()
        )
    }
    val executor = remember { Executors.newSingleThreadExecutor() }

    LaunchedEffect(Unit) {
        while (!accountCreated) {
            val hasAccount = prefs.getBoolean("account_created", false) ||
                !SafeGoTokenStore.get(activity, "supabase_access_token").isNullOrBlank() ||
                !SafeGoTokenStore.get(activity, "supabase_refresh_token").isNullOrBlank()
            if (hasAccount) accountCreated = true
            kotlinx.coroutines.delay(1000L)
        }
    }

    if (!accountCreated) Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(AppLanguage.text("SAFEGO-Konto erstellen"), color = Color(0xFF183153), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            Text(
                AppLanguage.text("Erstelle hier dein Konto. Danach kannst du dich im Elternbereich anmelden und Familienmitglieder verbinden."),
                color = Color(0xFF63758D),
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(AppLanguage.text("E-Mail")) }
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(AppLanguage.text("Passwort (mindestens 6 Zeichen)")) }
            )
            Button(
                enabled = !busy && email.contains("@") && password.length >= 6,
                onClick = {
                    if (busy) return@Button
                    busy = true
                    status = "Konto wird erstellt …"
                    val emailToCreate = email.trim()
                    val passwordToCreate = password
                    executor.execute {
                        val result = try {
                            SafeGoBackend.signUp(emailToCreate, passwordToCreate)
                            prefs.edit()
                                .putString("family_email", emailToCreate)
                                .putBoolean("account_created", true)
                                .apply()
                            "Konto erstellt. Falls eine E-Mail-Bestätigung verlangt wird, bestätige zuerst deine E-Mail. Danach kannst du dich im Elternbereich anmelden."
                        } catch (e: Exception) {
                            "Fehler: ${e.message ?: "Verbindung fehlgeschlagen"}"
                        }
                        activity.runOnUiThread {
                            status = result
                            busy = false
                            if (result.startsWith("Konto erstellt")) {
                                password = ""
                                accountCreated = true
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(if (busy) AppLanguage.text("Bitte warten …") else AppLanguage.text("Konto erstellen"), fontWeight = FontWeight.Bold)
            }
            if (status.isNotBlank()) {
                Text(AppLanguage.text(status), color = if (status.startsWith("Konto erstellt")) Color(0xFF16A98D) else Color(0xFFE5484D), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
