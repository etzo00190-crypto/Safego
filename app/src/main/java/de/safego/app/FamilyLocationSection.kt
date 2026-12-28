package de.safego.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.time.Instant
import java.time.Duration

@Composable
fun FamilyLocationSection(activity: MainActivity, subscriptionOnly: Boolean = false) {
    val prefs = activity.getSharedPreferences("safego_settings", Context.MODE_PRIVATE)
    var email by remember { mutableStateOf(prefs.getString("family_email", "") ?: "") }
    var password by remember { mutableStateOf("") }
    var token by remember { mutableStateOf(SafeGoTokenStore.get(activity, "supabase_access_token") ?: "") }
    var pairingCode by remember { mutableStateOf("") }
    var redeemCode by remember { mutableStateOf("") }
    var familyRole by remember { mutableStateOf(prefs.getString("family_role", "") ?: "") }
    var status by remember { mutableStateOf(if (token.isBlank()) "Mit SafeguardX-Konto anmelden oder neues Konto erstellen." else "SafeguardX-Konto ist angemeldet.") }
    var busy by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(prefs.getBoolean("family_sharing_enabled", false)) }
    var locations by remember { mutableStateOf("") }
    var parentLocationStatus by remember { mutableStateOf("Standortstatus wird geladen …") }
    var parentLocationCoordinates by remember { mutableStateOf("") }
    var parentLocationDetails by remember { mutableStateOf("") }
    val parentLocationRefreshInFlight = remember { AtomicBoolean(false) }
    var premiumStatus by remember { mutableStateOf("Noch nicht geprüft") }
    var premiumShared by remember { mutableStateOf(false) }
    var premiumPeriodEnd by remember { mutableStateOf("") }
    var familySummary by remember { mutableStateOf("Familienverbindung wird geladen …") }
    var familyConnected by remember { mutableStateOf(false) }
    var transferState by remember { mutableStateOf(prefs.getString("family_connection_state", "idle") ?: "idle") }
    var lastTransferAt by remember { mutableStateOf(prefs.getLong("family_last_upload_at", 0L)) }
    var lastUploadError by remember { mutableStateOf(prefs.getString("family_last_upload_error", "") ?: "") }
    var showUnlinkDialog by remember { mutableStateOf(false) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    val executor = remember { Executors.newSingleThreadExecutor() }

    LaunchedEffect(Unit) {
        while (true) {
            transferState = prefs.getString("family_connection_state", "idle") ?: "idle"
            lastTransferAt = prefs.getLong("family_last_upload_at", 0L)
            lastUploadError = prefs.getString("family_last_upload_error", "") ?: ""
            // A persisted "connected" flag is not proof of a current transfer.
            if (sharing && transferState == "connected" &&
                (lastTransferAt == 0L || System.currentTimeMillis() - lastTransferAt > 45000L)) {
                transferState = "lost"
                if (lastUploadError.isBlank()) {
                    lastUploadError = "Keine aktuelle Standortübertragung bestätigt. SafeguardX wartet auf einen neuen GPS-Fix."
                }
            }
            kotlinx.coroutines.delay(2000L)
        }
    }
    fun applyFamilyRows(rows: JSONArray) {
        val linked = rows.optJSONObject(0)
        activity.runOnUiThread {
            if (linked == null) {
                familyConnected = false
                familyRole = ""
                prefs.edit().remove("family_role").apply()
                parentLocationStatus = "Noch keine Familienkopplung für dieses Elternkonto gefunden."
                parentLocationCoordinates = ""
                parentLocationDetails = ""
                familySummary = "Noch kein Familienmitglied verbunden."
            } else {
                familyConnected = true
                val role = linked.optString("family_role")
                if (role == "parent" || role == "child") {
                    familyRole = role
                    prefs.edit().putString("family_role", role).apply()
                }
                val counterpart = linked.optString("linked_email").ifBlank { "SafeguardX-Konto" }
                familySummary = if (role == "parent") {
                    "Elternteil · Verbundenes Kinderkonto: $counterpart"
                } else {
                    "Kind · Verbundenes Elternkonto: $counterpart"
                }
            }
        }
    }

    fun refreshFamilyOverview(accessToken: String) {
        if (accessToken.isBlank()) return
        executor.execute {
            try {
                val rows = SafeGoBackend.withFreshSession(activity, accessToken) { freshToken -> SafeGoBackend.getMyFamily(freshToken) }
                applyFamilyRows(rows)
            } catch (_: Exception) {
                activity.runOnUiThread { familySummary = "Familienstatus momentan nicht abrufbar." }
            }
        }
    }

    fun refreshParentLocationStatus(accessToken: String) {
        if (accessToken.isBlank() || familyRole != "parent") return
        // Prevent the 15-second refresh loop and manual refresh button from
        // queuing duplicate network requests while one request is still running.
        if (!parentLocationRefreshInFlight.compareAndSet(false, true)) return
        executor.execute {
            try {
                val response = SafeGoBackend.withFreshSession(activity, accessToken) { freshToken ->
                    SafeGoBackend.getFamilyLocations(freshToken)
                }
                val rows = JSONObject(response).optJSONArray("raw") ?: JSONArray()
                val row = rows.optJSONObject(0)
                val locationStatus = row?.optString("location_status").orEmpty()
                val message = when {
                    row == null -> "Noch keine Familienkopplung für dieses Elternkonto gefunden."
                    locationStatus == "sharing_disabled" -> "Kinderkonto verbunden – Standortfreigabe auf dem Kindergerät ist serverseitig ausgeschaltet."
                    locationStatus == "no_location" -> "Standortfreigabe aktiv – SafeguardX hat noch keine GPS-Position vom Kindergerät erhalten."
                    locationStatus == "location_not_shared" -> "GPS-Position vorhanden, aber nicht zur Familienfreigabe freigegeben."
                    locationStatus == "available" -> {
                        val updatedAt = row.optString("updated_at")
                        val age = try { Duration.between(Instant.parse(updatedAt), Instant.now()).seconds.coerceAtLeast(0) } catch (_: Exception) { Long.MAX_VALUE }
                        when {
                            age == Long.MAX_VALUE -> "Standort ist verfügbar; Aktualisierungszeit unbekannt."
                            age < 120 -> "Standort ist verfügbar · zuletzt vor ${age} Sekunden aktualisiert."
                            else -> "Standort ist verfügbar, aber möglicherweise veraltet · vor ${age / 60} Minuten."
                        }
                    }
                    else -> "Standortstatus konnte nicht eindeutig bestimmt werden."
                }
                val lat = row?.optDouble("latitude", Double.NaN) ?: Double.NaN
                val lon = row?.optDouble("longitude", Double.NaN) ?: Double.NaN
                val coordinates = if (locationStatus == "available" && lat.isFinite() && lon.isFinite()) "$lat,$lon" else ""
                val accuracy = row?.optDouble("accuracy_m", Double.NaN) ?: Double.NaN
                val updatedAt = row?.optString("updated_at").orEmpty()
                val details = if (coordinates.isNotBlank()) {
                    val timeLabel = try {
                        java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm:ss", java.util.Locale.GERMANY)
                            .withZone(java.time.ZoneId.systemDefault()).format(Instant.parse(updatedAt))
                    } catch (_: Exception) { "Zeitpunkt unbekannt" }
                    "Koordinaten: $lat, $lon\nLetzte Übertragung: $timeLabel\nGPS-Genauigkeit: " +
                        if (accuracy.isFinite()) "ca. ${accuracy.toInt()} m" else "unbekannt"
                } else ""
                activity.runOnUiThread {
                    parentLocationStatus = message
                    parentLocationCoordinates = coordinates
                    parentLocationDetails = details
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    parentLocationStatus = "Standortstatus nicht abrufbar: ${e.message ?: "Verbindungsfehler"}"
                    parentLocationCoordinates = ""
                    parentLocationDetails = ""
                }
            } finally {
                parentLocationRefreshInFlight.set(false)
            }
        }
    }

    // Refresh the server-authoritative family role periodically. This recovers
    // automatically if the family link is created or restored while the screen is open.
    LaunchedEffect(token) {
        if (token.isNotBlank()) {
            while (true) {
                refreshFamilyOverview(token)
                kotlinx.coroutines.delay(30000L)
            }
        }
    }

    LaunchedEffect(token, familyRole) {
        if (token.isNotBlank() && familyRole == "parent") {
            while (true) {
                refreshParentLocationStatus(token)
                kotlinx.coroutines.delay(15000L)
            }
        }
    }

    var billingReady by remember { mutableStateOf(false) }
    val billingRef = remember { mutableStateOf<SafeGoBilling?>(null) }
    val currentToken = rememberUpdatedState(token)
    val billing = remember(activity) {
        SafeGoBilling(
            context = activity,
            onPurchaseForVerification = { purchaseToken, productId ->
                executor.execute {
                    try {
                        val result = SafeGoBackend.withFreshSession(activity, currentToken.value) { freshToken -> SafeGoBackend.verifyGooglePlayPurchase(freshToken, purchaseToken, productId) }
                        val verified = result.optBoolean("verified", false)
                        val premium = result.optBoolean("premiumFamilyLocation", false)
                        val state = result.optString("subscriptionStatus", "inactive")
                        if (verified && premium && (state == "active" || state == "cancelled")) {
                            activity.runOnUiThread {
                                premiumStatus = if (state == "cancelled") "Gekündigt – bis Laufzeitende aktiv" else "Aktiv"
                                premiumPeriodEnd = result.optString("periodEndsAt")
                                status = "Kauf erfolgreich geprüft. SafeguardX Family Premium ist aktiv."
                            }
                            billingRef.value?.acknowledgeVerifiedPurchase(purchaseToken) { acknowledged ->
                                activity.runOnUiThread {
                                    if (!acknowledged) status = "Premium ist geprüft und aktiv. Google Play bestätigt die Zahlung noch."
                                }
                            }
                        } else {
                            activity.runOnUiThread {
                                premiumStatus = "Nicht aktiviert"
                                status = "Google Play hat den Kauf nicht als aktives Premium-Abo bestätigt."
                            }
                        }
                    } catch (e: Exception) {
                        activity.runOnUiThread {
                            status = "Kaufprüfung fehlgeschlagen: ${e.message ?: "Bitte später erneut versuchen."}"
                        }
                    }
                }
            },
            onStatus = { message ->
                activity.runOnUiThread { status = message }
            }
        ).also { billingRef.value = it }
    }

    DisposableEffect(billing) {
        billing.connect { ready ->
            activity.runOnUiThread {
                billingReady = ready
            }
        }
        onDispose {
            billing.close()
            executor.shutdown()
        }
    }

    LaunchedEffect(token, billingReady) {
        if (token.isNotBlank() && billingReady) {
            billing.queryExistingPurchases()
        }
    }

    // Load the trusted server entitlement automatically whenever an account is available.
    // The server RPC also derives expiry from period_ends_at, so stale active flags cannot
    // keep Google Play Premium enabled after the paid period has ended.
    LaunchedEffect(token) {
        if (token.isNotBlank()) {
            executor.execute {
                try {
                    val entitlement = SafeGoBackend.withFreshSession(activity, token) { freshToken -> SafeGoBackend.getMyEntitlement(freshToken) }
                    val active = entitlement.optBoolean("premium_family_location", false)
                    val shared = entitlement.optBoolean("premium_shared_from_parent", false)
                    val state = entitlement.optString("subscription_status", "inactive")
                    val periodEnd = entitlement.optString("period_ends_at")
                    activity.runOnUiThread {
                        premiumStatus = when {
                            active && state == "cancelled" -> "Gekündigt – bis Laufzeitende aktiv"
                            active && state == "active" -> "Aktiv"
                            state == "past_due" -> "Zahlung ausstehend"
                            state == "expired" -> "Abgelaufen"
                            else -> "Nicht aktiviert"
                        }
                        premiumPeriodEnd = periodEnd
                        premiumShared = shared
                    }
                } catch (_: Exception) {
                    activity.runOnUiThread {
                        premiumStatus = "Prüfung momentan nicht möglich"
                    }
                }
            }
        } else {
            premiumStatus = "Noch nicht geprüft"
            premiumPeriodEnd = ""
        }
    }

    fun runBackend(action: () -> String) {
        if (busy) return
        busy = true
        status = "Bitte warten …"
        executor.execute {
            val result = try { action() } catch (e: Exception) { "Fehler: ${e.message ?: "Verbindung fehlgeschlagen"}" }
            activity.runOnUiThread {
                status = result
                busy = false
            }
        }
    }

    fun enableFamilySharing() {
        runBackend {
            if (!SafeGoBackend.setSharing(token, true)) {
                throw IllegalStateException("Der Server konnte die Standortfreigabe nicht aktivieren.")
            }
            prefs.edit().putBoolean("family_sharing_enabled", true).apply()
            val serviceIntent = Intent(activity, SafeGoProtectionService::class.java)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                activity.startForegroundService(serviceIntent)
            } else {
                activity.startService(serviceIntent)
            }
            activity.runOnUiThread { sharing = true }
            "Standortfreigabe eingeschaltet. Der Standort wird jetzt auch ohne Schutzmodus im Hintergrund geteilt."
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) enableFamilySharing()
        else status = "Standortfreigabe nicht aktiviert: SafeguardX benötigt die Standortberechtigung."
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFFFFF))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (!subscriptionOnly) {
            Text(AppLanguage.text("Wer richtet SafeguardX ein?"), color = Color(0xFF183153), style = MaterialTheme.typography.titleMedium)
            Text(AppLanguage.text("Wähle aus, welches Gerät du gerade einrichtest. Die Auswahl kannst du später ändern."), color = Color(0xFF63758D), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        familyRole = "parent"
                        prefs.edit().putString("family_role", "parent").apply()
                        pairingCode = ""
                        redeemCode = ""
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (familyRole == "parent") Color(0xFF2878E8) else Color(0xFFEAF2FF),
                        contentColor = if (familyRole == "parent") Color.White else Color(0xFF2878E8)
                    )
                ) { Text(AppLanguage.text("Elternteil")) }
                Button(
                    onClick = {
                        familyRole = "child"
                        prefs.edit().putString("family_role", "child").apply()
                        pairingCode = ""
                        redeemCode = ""
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (familyRole == "child") Color(0xFF2878E8) else Color(0xFFEAF2FF),
                        contentColor = if (familyRole == "child") Color.White else Color(0xFF2878E8)
                    )
                ) { Text(AppLanguage.text("Kind")) }
            }
            if (familyRole == "parent") {
                Text(AppLanguage.text("Eltern-Gerät: Erstelle ein Elternkonto. Danach gibst du hier den Verbindungscode vom Kinder-Gerät ein."), color = Color(0xFF63758D), style = MaterialTheme.typography.bodySmall)
            } else if (familyRole == "child") {
                Text(AppLanguage.text("Kinder-Gerät: Erstelle ein eigenes kostenloses Konto. Danach erzeugst du einen Verbindungscode für dein Elternteil."), color = Color(0xFF63758D), style = MaterialTheme.typography.bodySmall)
            } else {
                Text(AppLanguage.text("Wähle Elternteil oder Kind, um die passenden Einrichtungsschritte zu sehen."), color = Color(0xFF63758D), style = MaterialTheme.typography.bodySmall)
            }
            Text(AppLanguage.text("Deine Familie"), color = Color(0xFF183153), style = MaterialTheme.typography.titleMedium)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = if (familyConnected) Color(0xFFE9F8F3) else Color(0xFFF2F6FC))
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(if (familyConnected) "●" else "○", color = if (familyConnected) Color(0xFF16A98D) else Color(0xFF8A9AB0))
                        Text(if (familyConnected) AppLanguage.text("Familienmitglied verbunden") else AppLanguage.text("Noch nicht verbunden"), color = Color(0xFF183153), style = MaterialTheme.typography.titleSmall)
                    }
                    Text(AppLanguage.text(familySummary), color = Color(0xFF63758D), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(
                        enabled = !busy && token.isNotBlank(),
                        onClick = {
                            runBackend {
                                val rows = SafeGoBackend.withFreshSession(activity, token) { freshToken -> SafeGoBackend.getMyFamily(freshToken) }
                                applyFamilyRows(rows)
                                if (rows.length() > 0) "Familienstatus aktualisiert." else "Es ist noch kein Familienmitglied verbunden."
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(AppLanguage.text("Familienstatus aktualisieren")) }
                }
            }
            Text(AppLanguage.text("Standortübertragung"), color = Color(0xFF183153), style = MaterialTheme.typography.titleMedium)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = when (transferState) {
                        "connected" -> Color(0xFFE9F8F3)
                        "lost" -> Color(0xFFFFF0EF)
                        "connecting" -> Color(0xFFFFF8E8)
                        else -> Color(0xFFF2F6FC)
                    }
                )
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        when {
                            !sharing -> "Standortfreigabe ausgeschaltet"
                            transferState == "connected" -> "● Standort wird übertragen"
                            transferState == "lost" -> "● Verbindung unterbrochen – erneuter Versuch läuft"
                            transferState == "connecting" -> "● Verbindung wird hergestellt …"
                            else -> "Standortfreigabe wird gestartet …"
                        },
                        color = when (transferState) {
                            "connected" -> Color(0xFF13866F)
                            "lost" -> Color(0xFFD04444)
                            "connecting" -> Color(0xFF9A6A00)
                            else -> Color(0xFF63758D)
                        },
                        style = MaterialTheme.typography.titleSmall
                    )
                    if (lastTransferAt > 0L) {
                        Text(AppLanguage.text("Letzte erfolgreiche Übertragung: ") + java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.GERMANY).format(java.util.Date(lastTransferAt)), color = Color(0xFF63758D), style = MaterialTheme.typography.bodySmall)
                    }
                    if (transferState == "lost") {
                        Text(AppLanguage.text("SafeguardX versucht automatisch, die Verbindung wiederherzustellen. Bis dahin wird kein aktueller Standort geteilt."), color = Color(0xFF63758D), style = MaterialTheme.typography.bodySmall)
                        if (lastUploadError.isNotBlank()) {
                            Text(AppLanguage.text("Letzter Übertragungsfehler: $lastUploadError"), color = Color(0xFFD04444), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (familyRole == "parent" && token.isNotBlank()) {
                Text(parentLocationStatus, color = Color(0xFF2878E8), style = MaterialTheme.typography.bodySmall)
                if (parentLocationDetails.isNotBlank()) {
                    Text(parentLocationDetails, color = Color(0xFF183153), style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(
                    enabled = !busy,
                    onClick = { refreshParentLocationStatus(token) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(AppLanguage.text("Standort jetzt aktualisieren")) }
                if (parentLocationCoordinates.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            val parts = parentLocationCoordinates.split(",")
                            if (parts.size == 2) {
                                val mapIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:${parts[0]},${parts[1]}?q=${parts[0]},${parts[1]}(SafeguardX-Kinderstandort)"))
                                activity.startActivity(mapIntent)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(AppLanguage.text("Kinderstandort auf Karte öffnen")) }
                }
            }
            }
            if (subscriptionOnly) {
            Text(AppLanguage.text("Familien-Standort"), color = Color(0xFF183153), style = MaterialTheme.typography.titleMedium)
            Text(AppLanguage.text("Family Premium · 6,99 € / 7,49 $ monatlich oder 59,99 € / 64,99 $ jährlich (28 % sparen)"), color = Color(0xFF16A98D), style = MaterialTheme.typography.bodyMedium)
            Text(AppLanguage.text("Ein Abo für 1 Elternteil + 1 Kind. Das Kind benötigt ein eigenes kostenloses SafeguardX-Konto, aber kein zweites Premium-Abo."), color = Color(0xFF63758D), style = MaterialTheme.typography.bodySmall)
            Text(AppLanguage.text("Premium-Status: $premiumStatus"), color = Color(0xFF63758D), style = MaterialTheme.typography.bodySmall)
            if (premiumPeriodEnd.isNotBlank()) {
                Text(AppLanguage.text("Laufzeitende: $premiumPeriodEnd"), color = Color(0xFF63758D), style = MaterialTheme.typography.bodySmall)
            }
            if (token.isNotBlank()) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        val subscriptions = Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://play.google.com/store/account/subscriptions?package=de.safego.app")
                        )
                        activity.startActivity(subscriptions)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(AppLanguage.text("Abo bei Google Play verwalten oder kündigen")) }
            }
            if (token.isNotBlank() && !premiumShared) {
                val accountId = prefs.getString("supabase_user_id", "").orEmpty()
                Button(
                    enabled = !busy && billingReady && accountId.isNotBlank() &&
                        billing.isProductAvailable(SafeGoBilling.MONTHLY_PRODUCT_ID),
                    onClick = {
                        if (accountId.isBlank()) {
                            status = "Bitte einmal abmelden und erneut anmelden, damit SafeguardX deine Konto-ID sicher zuordnen kann."
                        } else {
                            billing.launchPurchase(activity, accountId, SafeGoBilling.MONTHLY_PRODUCT_ID)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(AppLanguage.text("Monatlich · 6,99 € / 7,49 $")) }
                OutlinedButton(
                    enabled = !busy && billingReady && accountId.isNotBlank() &&
                        billing.isProductAvailable(SafeGoBilling.YEARLY_PRODUCT_ID),
                    onClick = {
                        if (accountId.isBlank()) {
                            status = "Bitte einmal abmelden und erneut anmelden, damit SafeguardX deine Konto-ID sicher zuordnen kann."
                        } else {
                            billing.launchPurchase(activity, accountId, SafeGoBilling.YEARLY_PRODUCT_ID)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(AppLanguage.text("Jährlich · 59,99 € / 64,99 $")) }
                OutlinedButton(
                    enabled = !busy && billingReady,
                    onClick = { billing.queryExistingPurchases() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(AppLanguage.text("Käufe wiederherstellen")) }
                if (!billingReady) {
                    Text(AppLanguage.text("Google Play-Abos sind derzeit noch nicht eingerichtet. Der Kaufknopf wird erst nach der Play-Store-Einrichtung aktiv."), color = Color(0xFF63758D), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (premiumShared) {
                Text(AppLanguage.text("Family Premium ist über das Elternteil freigeschaltet. Für dieses Kinderkonto ist kein zweites Abo nötig."), color = Color(0xFF16A98D), style = MaterialTheme.typography.bodyMedium)
            }
            }
            if (token.isBlank() && !subscriptionOnly) {
                Text(AppLanguage.text("Ein neues SafeguardX-Konto kannst du unten auf der Startseite erstellen. Mit einem bestehenden Konto kannst du dich hier anmelden."), color = Color(0xFF63758D))
                OutlinedTextField(
                    value = email, onValueChange = { email = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(AppLanguage.text("E-Mail")) }
                )
                OutlinedTextField(
                    value = password, onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(AppLanguage.text("Passwort")) }
                )
                OutlinedButton(
                    enabled = !busy && email.contains("@") && password.length >= 6,
                    onClick = {
                        runBackend {
                            val session = SafeGoBackend.signIn(email, password)
                            prefs.edit()
                                .putString("family_email", email.trim())
                                .putString("supabase_user_id", session.userId)
                                .apply()
                            SafeGoTokenStore.put(activity, "supabase_access_token", session.accessToken)
                            SafeGoTokenStore.put(activity, "supabase_refresh_token", session.refreshToken)
                            activity.runOnUiThread { token = session.accessToken }
                            "Angemeldet. Dieses Konto kann jetzt koppeln oder einen Standort freigeben."
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(AppLanguage.text("Anmelden")) }
            } else if (token.isBlank() && subscriptionOnly) {
                Text(AppLanguage.text("Bitte melde dich zuerst im Reiter Familie mit deinem SafeguardX-Konto an. Dein Anmeldestatus gilt anschließend auch hier für die Abo-Verwaltung."), color = Color(0xFF63758D))
            } else {
                Text(if (AppLanguage.isEnglish) "Signed in as ${prefs.getString("family_email", "SafeguardX user")}" else "Angemeldet als ${prefs.getString("family_email", "SafeguardX Nutzer")}", color = Color(0xFF63758D))
                if (subscriptionOnly) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        runBackend {
                            val entitlement = SafeGoBackend.withFreshSession(activity, token) { freshToken -> SafeGoBackend.getMyEntitlement(freshToken) }
                            val active = entitlement.optBoolean("premium_family_location", false)
                            val shared = entitlement.optBoolean("premium_shared_from_parent", false)
                            val state = entitlement.optString("subscription_status", "inactive")
                            val periodEnd = entitlement.optString("period_ends_at")
                            activity.runOnUiThread {
                                premiumStatus = when {
                                    active && state == "cancelled" -> "Gekündigt – bis Laufzeitende aktiv"
                                    active && state == "active" -> "Aktiv"
                                    state == "past_due" -> "Zahlung ausstehend"
                                    state == "expired" -> "Abgelaufen"
                                    else -> "Nicht aktiviert"
                                }
                                premiumPeriodEnd = periodEnd
                                premiumShared = shared
                            }
                            when {
                                active && (state == "active" || state == "cancelled") && shared -> "Family Premium wird vom verknüpften Elternteil bezahlt. Kein zweites Abo nötig."
                                active && (state == "active" || state == "cancelled") -> "Premium ist bis zum angezeigten Laufzeitende verfügbar."
                                state == "past_due" -> "Die Zahlung ist ausstehend. Bitte prüfe dein Google-Play-Abo."
                                state == "expired" -> "Dein Premium-Abo ist abgelaufen."
                                else -> "Für dieses Konto ist noch kein Premium-Abo freigeschaltet."
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(AppLanguage.text("Premium-Status prüfen")) }
                }
                if (!subscriptionOnly) {
                if (familyRole == "child") {
                    Button(
                        enabled = !busy,
                        onClick = {
                            runBackend {
                                val code = SafeGoBackend.withFreshSession(activity, token) { freshToken -> SafeGoBackend.createPairingCode(freshToken) }
                                activity.runOnUiThread { pairingCode = code }
                                "Kopplungscode erstellt. Er ist 10 Minuten gültig. Gib ihn nur deinem Elternteil."
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(AppLanguage.text("Verbindungscode erstellen")) }
                    if (pairingCode.isNotBlank()) {
                        Text(AppLanguage.text("Code für dein Elternteil: $pairingCode"), color = Color(0xFF16A98D), style = MaterialTheme.typography.titleLarge)
                        Text(AppLanguage.text("Der Code ist 10 Minuten gültig. Teile ihn nur mit deinem Elternteil."), color = Color(0xFF63758D), style = MaterialTheme.typography.bodySmall)
                    }
                } else if (familyRole == "parent") {
                    OutlinedTextField(
                        value = redeemCode, onValueChange = { redeemCode = it.uppercase().take(8) },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(AppLanguage.text("Verbindungscode vom Kinder-Gerät")) }
                    )
                    OutlinedButton(
                        enabled = !busy && redeemCode.length == 8,
                        onClick = {
                            runBackend {
                                if (SafeGoBackend.redeemPairingCode(token, redeemCode)) {
                                    val rows = SafeGoBackend.withFreshSession(activity, token) { freshToken -> SafeGoBackend.getMyFamily(freshToken) }
                                    activity.runOnUiThread { redeemCode = "" }
                                    applyFamilyRows(rows)
                                    "Kind erfolgreich gekoppelt. Die Familienübersicht wurde aktualisiert."
                                } else "Code ungültig, abgelaufen oder bereits verwendet."
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(AppLanguage.text("Kinderkonto verbinden")) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !busy,
                        onClick = {
                            if (sharing) {
                                runBackend {
                                    SafeGoBackend.withFreshSession(activity, token) { freshToken -> SafeGoBackend.stopSharing(freshToken) }
                                    prefs.edit().putBoolean("family_sharing_enabled", false).apply()
                                    if (!activity.protectionEnabled) {
                                        activity.stopService(Intent(activity, SafeGoProtectionService::class.java))
                                    }
                                    activity.runOnUiThread { sharing = false }
                                    "Standortfreigabe beendet."
                                }
                            } else {
                                val fineGranted = activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                val coarseGranted = activity.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                if (fineGranted || coarseGranted) {
                                    enableFamilySharing()
                                } else {
                                    locationPermissionLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.ACCESS_FINE_LOCATION,
                                            Manifest.permission.ACCESS_COARSE_LOCATION
                                        )
                                    )
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text(if (sharing) AppLanguage.text("Freigabe beenden") else AppLanguage.text("Standort teilen")) }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            runBackend {
                                val response = SafeGoBackend.withFreshSession(activity, token) { freshToken -> SafeGoBackend.getFamilyLocations(freshToken) }
                                val array = JSONObject(response).optJSONArray("raw") ?: JSONArray()
                                if (array.length() == 0) "Keine Familienkopplung gefunden. Bitte die Verbindung zwischen Eltern- und Kinderkonto prüfen."
                                else {
                                    val first = array.getJSONObject(0)
                                    val locationStatus = first.optString("location_status", "unknown")
                                    if (locationStatus != "available") {
                                        when (locationStatus) {
                                            "sharing_disabled" -> "Das Kinderkonto ist verbunden, aber die Standortfreigabe ist serverseitig ausgeschaltet."
                                            "no_location" -> "Die Freigabe ist aktiv, aber SafeguardX hat noch keine GPS-Position vom Kinder-Handy erhalten."
                                            "location_not_shared" -> "Eine Position ist gespeichert, aber nicht zur Familienfreigabe freigegeben."
                                            else -> "Der Standortstatus konnte nicht eindeutig bestimmt werden."
                                        }
                                    } else {
                                    val lat = first.getDouble("latitude")
                                    val lon = first.getDouble("longitude")
                                    val updatedAt = first.optString("updated_at")
                                    val accuracy = first.optDouble("accuracy_m", -1.0)
                                    val ageSeconds = try {
                                        Duration.between(Instant.parse(updatedAt), Instant.now()).seconds.coerceAtLeast(0)
                                    } catch (_: Exception) { Long.MAX_VALUE }
                                    val timeLabel = when {
                                        ageSeconds == Long.MAX_VALUE -> "Zeitpunkt unbekannt"
                                        ageSeconds < 60 -> "vor weniger als 1 Minute"
                                        ageSeconds < 3600 -> "vor " + (ageSeconds / 60) + " Minuten"
                                        else -> "vor " + (ageSeconds / 3600) + " Stunden"
                                    }
                                    val staleWarning = if (ageSeconds > 120) "Standort möglicherweise veraltet." else "Standort vor weniger als 2 Minuten aktualisiert."
                                    val accuracyLabel = if (accuracy >= 0) "GPS-Genauigkeit: etwa " + accuracy.toInt() + " m." else "GPS-Genauigkeit unbekannt."
                                    activity.runOnUiThread {
                                        locations = "Letzter Standort: $lat, $lon\nAktualisierung: $timeLabel\n$accuracyLabel\n$staleWarning"
                                        val map = Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=$lat,$lon"))
                                        activity.startActivity(map)
                                    }
                                    "Karte geöffnet. " + staleWarning
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text(AppLanguage.text("Standort ansehen")) }
                }
                OutlinedButton(
                    enabled = !busy,
                    onClick = { showUnlinkDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFF8A80))
                ) { Text(AppLanguage.text("Familienkopplung aufheben")) }
                OutlinedButton(
                    enabled = !busy,
                    onClick = { showDeleteAccountDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFF8A80))
                ) { Text(AppLanguage.text("SafeguardX-Konto endgültig löschen")) }
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        runBackend {
                            // The shared helper refreshes only on HTTP 401 and retries once.
                            SafeGoBackend.withFreshSession(activity, token) { freshToken ->
                                SafeGoBackend.stopSharing(freshToken)
                            }
                            prefs.edit()
                                .remove("supabase_user_id")
                                .putBoolean("family_sharing_enabled", false)
                                .apply()
                            if (!prefs.getBoolean("protection_enabled", false)) {
                                activity.stopService(Intent(activity, SafeGoProtectionService::class.java))
                            }
                            SafeGoTokenStore.remove(activity, "supabase_access_token")
                            SafeGoTokenStore.remove(activity, "supabase_refresh_token")
                            activity.runOnUiThread {
                                token = ""
                                sharing = false
                                pairingCode = ""
                                locations = ""
                            }
                            "Abgemeldet. Die serverseitige Standortfreigabe wurde beendet."
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(AppLanguage.text("Abmelden")) }
            }
            if (locations.isNotBlank()) {
                Text(
                    locations,
                    color = Color(0xFF2878E8),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            }
            Text(AppLanguage.text(status), color = Color(0xFF16A98D), style = MaterialTheme.typography.bodySmall)
            Text(
                AppLanguage.text("Standort wird nur nach bewusster Freigabe geteilt. Die Freigabe ist sichtbar und kann hier beendet werden. Bei fehlendem Netz oder GPS kann der angezeigte Standort veraltet sein."),
                color = Color(0xFF71829A), style = MaterialTheme.typography.bodySmall
            )
        }
    }
    if (showDeleteAccountDialog) {
        AlertDialog(
            onDismissRequest = { if (!busy) showDeleteAccountDialog = false },
            title = { Text(AppLanguage.text("Konto endgültig löschen?")) },
            text = {
                Text(
                    AppLanguage.text("Dein SafeguardX-Konto wird dauerhaft gelöscht. Familienverbindungen und gespeicherte Standortfreigaben werden entfernt; zugehörige Kontodaten werden gelöscht, soweit sie dem Konto zugeordnet sind. Diese Aktion kann nicht rückgängig gemacht werden. Ein Google-Play-Abo wird dadurch NICHT automatisch gekündigt – kündige es vorher separat in Google Play.")
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        showDeleteAccountDialog = false
                        runBackend {
                            SafeGoBackend.withFreshSession(activity, token) { freshToken -> SafeGoBackend.deleteMyAccount(freshToken) }
                            activity.runOnUiThread {
                                prefs.edit()
                                    .remove("supabase_user_id")
                                    .remove("family_email")
                                    .remove("emergency_contact")
                                    .putBoolean("family_sharing_enabled", false)
                                    .apply()
                                activity.updateProtectionMode(false)
                                SafeGoTokenStore.remove(activity, "supabase_access_token")
                                SafeGoTokenStore.remove(activity, "supabase_refresh_token")
                                token = ""
                                email = ""
                                password = ""
                                sharing = false
                                pairingCode = ""
                                redeemCode = ""
                                locations = ""
                                premiumStatus = "Noch nicht geprüft"
                                premiumPeriodEnd = ""
                                premiumShared = false
                            }
                            "Dein SafeguardX-Konto wurde gelöscht. Du bist abgemeldet."
                        }
                    }
                ) { Text(AppLanguage.text("Endgültig löschen"), color = Color(0xFFFF8A80)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAccountDialog = false }) { Text(AppLanguage.text("Abbrechen")) }
            }
        )
    }
    if (showUnlinkDialog) {
        AlertDialog(
            onDismissRequest = { if (!busy) showUnlinkDialog = false },
            title = { Text(AppLanguage.text("Familienkopplung aufheben?")) },
            text = { Text(AppLanguage.text("Alle Familienverbindungen dieses Kontos werden getrennt. Das andere Konto kann deinen Standort danach nicht mehr über diese Kopplung abrufen. Diese Aktion kann nicht rückgängig gemacht werden.")) },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        showUnlinkDialog = false
                        runBackend {
                            val removed = SafeGoBackend.withFreshSession(activity, token) { freshToken -> SafeGoBackend.unlinkFamily(freshToken) }
                            activity.runOnUiThread {
                                locations = ""
                                pairingCode = ""
                                familyConnected = false
                                familySummary = "Noch kein Familienmitglied verbunden."
                            }
                            if (removed) "Familienkopplung wurde aufgehoben."
                            else "Es wurde keine aktive Familienkopplung gefunden."
                        }
                    }
                ) { Text(AppLanguage.text("Aufheben"), color = Color(0xFFFF8A80)) }
            },
            dismissButton = {
                TextButton(onClick = { showUnlinkDialog = false }) { Text(AppLanguage.text("Abbrechen")) }
            }
        )
    }
}
