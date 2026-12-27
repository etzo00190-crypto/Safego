package de.safego.app

import android.Manifest
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    private var sosToneGenerator: ToneGenerator? = null
    private var sosVibrator: Vibrator? = null
    private val sosHandler = android.os.Handler(Looper.getMainLooper())
    private val sosToneRunnable = object : Runnable {
        override fun run() {
            try { sosToneGenerator?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 1100) } catch (_: Exception) { }
            sosHandler.postDelayed(this, 1500L)
        }
    }

    fun startSosAlarm() {
        stopSosAlarm()
        try {
            sosToneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            sosToneRunnable.run()
        } catch (_: Exception) { }
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as Vibrator
            }
            sosVibrator = vibrator
            val pattern = longArrayOf(0, 500, 250, 500, 250, 900)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0))
            else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, 0)
            }
        } catch (_: Exception) { }
    }

    fun stopSosAlarm() {
        sosHandler.removeCallbacks(sosToneRunnable)
        try { sosToneGenerator?.stopTone(); sosToneGenerator?.release() } catch (_: Exception) { }
        sosToneGenerator = null
        try { sosVibrator?.cancel() } catch (_: Exception) { }
        sosVibrator = null
    }

    override fun onDestroy() {
        stopSosAlarm()
        super.onDestroy()
    }
    var protectionEnabled by mutableStateOf(false)
        private set
    var stepSensorAvailable by mutableStateOf(false)
        private set
    var overlayPermissionGranted by mutableStateOf(false)
        private set
    var serviceRunning by mutableStateOf(false)
        private set

    fun refreshServiceState() {
        serviceRunning = SafeGoProtectionService.isRunning
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        stepSensorAvailable = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) != null
        overlayPermissionGranted = Settings.canDrawOverlays(this)
        protectionEnabled = getSharedPreferences("safego_settings", MODE_PRIVATE).getBoolean("protection_enabled", false)
        setContent { SafeGoScreen(this) }
        if (protectionEnabled) {
            val serviceIntent = Intent(this, SafeGoProtectionService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
            else startService(serviceIntent)
        }
    }

    override fun onResume() {
        super.onResume()
        overlayPermissionGranted = Settings.canDrawOverlays(this)
        refreshServiceState()
    }

    fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        startActivity(intent)
    }

    private fun recordSafetyEvent(message: String) {
        val prefs = getSharedPreferences("safego_settings", MODE_PRIVATE)
        val current = prefs.getString("safety_events", "").orEmpty()
        val entry = "${System.currentTimeMillis()}|$message"
        val updated = (listOf(entry) + current.lines().filter { it.isNotBlank() }).take(50)
        prefs.edit().putString("safety_events", updated.joinToString("\n")).apply()
    }

    fun openEmergencyDialer() {
        startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:112")))
        recordSafetyEvent("Notrufnummer 112 im Telefonfeld geöffnet")
    }

    fun openContactDialer(phone: String) {
        startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phone)}")))
        recordSafetyEvent("Anruf beim Notfallkontakt vorbereitet")
    }

    fun prepareLocationSms(phone: String, onReady: (Boolean) -> Unit) {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            onReady(false)
            return
        }
        fetchCurrentLocation { location ->
            val body = if (location != null) {
                val mapUrl = "https://maps.google.com/?q=${location.latitude},${location.longitude}"
                "Ich brauche Hilfe. Mein aktueller Standort: $mapUrl (Genauigkeit ca. ${location.accuracy.toInt()} m)."
            } else {
                "Ich brauche Hilfe. Mein aktueller Standort konnte gerade nicht ermittelt werden."
            }
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("smsto:${Uri.encode(phone)}")
                putExtra("sms_body", body)
            }
            try {
                startActivity(intent)
                recordSafetyEvent("Standort-SMS an Notfallkontakt vorbereitet")
                onReady(true)
            } catch (_: android.content.ActivityNotFoundException) {
                Toast.makeText(this, "Keine SMS-App gefunden.", Toast.LENGTH_LONG).show()
                onReady(false)
            }
        }
    }
    fun testWarningOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Bitte zuerst das Einblenden über anderen Apps erlauben.", Toast.LENGTH_LONG).show()
            openOverlayPermissionSettings()
            return
        }
        startService(Intent(this, SafeGoWarningOverlayService::class.java))
    }

    fun updateProtectionMode(enabled: Boolean) {
        protectionEnabled = enabled
        getSharedPreferences("safego_settings", MODE_PRIVATE).edit().putBoolean("protection_enabled", enabled).apply()
        val intent = Intent(this, SafeGoProtectionService::class.java)
        if (enabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
        } else {
            stopService(intent)
        }
    }

    @Suppress("DEPRECATION")
    fun fetchCurrentLocation(onResult: (Location?) -> Unit) {
        val manager = getSystemService(LOCATION_SERVICE) as LocationManager
        try {
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { manager.isProviderEnabled(it) }
            if (providers.isEmpty()) {
                onResult(null)
                return
            }

            val lastKnown = providers.mapNotNull { provider ->
                try { manager.getLastKnownLocation(provider) } catch (_: SecurityException) { null }
            }.maxByOrNull { it.time }

            if (lastKnown != null && System.currentTimeMillis() - lastKnown.time < 120_000L) {
                onResult(lastKnown)
                return
            }

            var delivered = false
            fun deliver(location: Location?) {
                if (!delivered && location != null) {
                    delivered = true
                    onResult(location)
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                providers.forEach { provider ->
                    manager.getCurrentLocation(provider, null, mainExecutor) { location ->
                        deliver(location)
                    }
                }
            } else {
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        if (!delivered) {
                            delivered = true
                            manager.removeUpdates(this)
                            onResult(location)
                        }
                    }
                }
                manager.requestSingleUpdate(providers.first(), listener, Looper.getMainLooper())
            }
            postDelayedLocationTimeout(onResult = { if (!delivered) onResult(null) })
        } catch (_: SecurityException) {
            onResult(null)
        } catch (_: IllegalArgumentException) {
            onResult(null)
        }
    }

    private fun postDelayedLocationTimeout(onResult: () -> Unit) {
        android.os.Handler(Looper.getMainLooper()).postDelayed({ onResult() }, 15_000L)
    }
}

private val Navy = Color(0xFFF3F8FF)
private val Blue = Color(0xFF2878E8)
private val Mint = Color(0xFF16B99A)
private val Muted = Color(0xFF63758D)
private val WarningRed = Color(0xFFE5484D)
private val Ink = Color(0xFF183153)
private val SoftBlue = Color(0xFFEAF3FF)
private val CardWhite = Color(0xFFFFFFFF)

@Composable
private fun SafeGoScreen(activity: MainActivity) {
    var gpsUiState by remember { mutableStateOf("inactive") }
    var familySharingUi by remember { mutableStateOf(false) }
    var emergencyContactUi by remember { mutableStateOf(false) }
    var locationPermissionUi by remember { mutableStateOf(false) }
    var motionPermissionUi by remember { mutableStateOf(false) }
    var notificationPermissionUi by remember { mutableStateOf(false) }
    var overlayPermissionUi by remember { mutableStateOf(false) }
    var recentSafetyEvents by remember { mutableStateOf(emptyList<String>()) }
    var allSafetyEvents by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Unit) {
        while (true) {
            activity.refreshServiceState()
            val prefs = activity.getSharedPreferences("safego_settings", android.content.Context.MODE_PRIVATE)
            gpsUiState = prefs.getString("gps_status", "inactive") ?: "inactive"
            familySharingUi = prefs.getBoolean("family_sharing_enabled", false)
            emergencyContactUi = !prefs.getString("emergency_contact", "").isNullOrBlank()
            locationPermissionUi = activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                activity.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            motionPermissionUi = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                activity.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
            notificationPermissionUi = Build.VERSION.SDK_INT < 33 ||
                activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            overlayPermissionUi = android.provider.Settings.canDrawOverlays(activity)
            allSafetyEvents = prefs.getString("safety_events", "").orEmpty()
                .lines().filter { it.isNotBlank() }
            recentSafetyEvents = allSafetyEvents.take(5)
            kotlinx.coroutines.delay(1500L)
        }
    }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showPremiumPopup by remember { mutableStateOf(false) }
    var permissionDenied by remember { mutableStateOf(false) }
    var locationStatus by remember { mutableStateOf("Noch kein Standort abgerufen.") }
    var showSosDialog by remember { mutableStateOf(false) }
    var showSosAlarmDialog by remember { mutableStateOf(false) }
    var showContactDialog by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showImpressumDialog by remember { mutableStateOf(false) }
    var showClearSafetyEventsDialog by remember { mutableStateOf(false) }
    var showAllSafetyEventsDialog by remember { mutableStateOf(false) }
    var contactNumber by remember { mutableStateOf(activity.getSharedPreferences("safego_settings", android.content.Context.MODE_PRIVATE).getString("emergency_contact", "") ?: "") }
    var contactDraft by remember { mutableStateOf(contactNumber) }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionDenied = !granted
        if (granted) activity.updateProtectionMode(true)
    }

    var locationPermissionGranted by remember {
        mutableStateOf(
            activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            activity.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }
    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        locationPermissionGranted =
            results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        Toast.makeText(
            activity,
            if (locationPermissionGranted) "Standortberechtigung erteilt." else "Standortberechtigung nicht erteilt.",
            Toast.LENGTH_LONG
        ).show()
    }

    val recognitionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            if (Build.VERSION.SDK_INT >= 33 &&
                activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                activity.updateProtectionMode(true)
            }
        } else {
            permissionDenied = true
        }
    }

    MaterialTheme(colorScheme = lightColorScheme(primary = Blue, secondary = Mint, background = Navy, surface = CardWhite, onPrimary = Color.White, onSecondary = Color.White, onBackground = Ink, onSurface = Ink, error = WarningRed)) {
        if (showPrivacyDialog) {
            AlertDialog(
                onDismissRequest = { showPrivacyDialog = false },
                title = { Text("Datenschutz – SAFEGO") },
                text = {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            "Vorläufige Datenschutzhinweise",
                            fontWeight = FontWeight.Bold,
                            color = Ink
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("SAFEGO kann je nach Nutzung Standortdaten, Kontodaten und eine freiwillig hinterlegte Notfallkontakt-Telefonnummer verarbeiten.")
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Standort: Die Standortfunktion kann die Position des Geräts verwenden, um die experimentelle Prüfung kartierter Straßen in der Nähe zu ermöglichen. Bei aktivierter Familienfreigabe wird der Standort an das verknüpfte Familienkonto übertragen.")
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Konto und Familie: Für die Familienfunktionen werden Anmeldedaten und Informationen zur Familienverknüpfung über den SAFEGO-Backenddienst verarbeitet.")
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Notfallfunktionen: Die Notfallkontakt-Nummer wird lokal auf dem Gerät gespeichert. Anrufe und SMS werden nur vorbereitet; der Nutzer bestätigt sie selbst.")
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Die Umgebungswarnungen nutzen experimentelle OpenStreetMap-Kartendaten. Sie können Straßen, Kreuzungen oder Querungsstellen übersehen oder Fehlalarme auslösen. Sie messen keinen Live-Verkehr und erkennen keine sichere Gehwegkante. GPS-Ausfall und Unterbrechungen der Familien-Standortübertragung werden separat gemeldet.")
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Diese Hinweise sind noch nicht die vollständige, veröffentlichungsfertige Datenschutzerklärung. Betreiberangaben, konkrete Speicherfristen, Dienstleister, Hosting-Standorte und Betroffenenrechte müssen vor Veröffentlichung ergänzt und rechtlich geprüft werden.")
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showPrivacyDialog = false }) { Text("Schließen") }
                }
            )
        }
        if (showImpressumDialog) {
            AlertDialog(
                onDismissRequest = { showImpressumDialog = false },
                title = { Text("Impressum – SAFEGO") },
                text = {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            "Vorläufige Anbieterinformationen",
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Angaben gemäß § 5 DDG")
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Anbieter / verantwortliche Stelle: [Name oder Unternehmen]")
                        Text("Anschrift: [Vollständige ladungsfähige Anschrift]")
                        Text("Kontakt: [E-Mail-Adresse]")
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Weitere Angaben, soweit gesetzlich erforderlich (zum Beispiel Vertretungsberechtigte, Register und Umsatzsteuer-ID): [Vor Veröffentlichung ergänzen]")
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Diese Angaben sind Platzhalter und kein vollständiges Impressum. Vor Veröffentlichung müssen die tatsächlichen Anbieterangaben eingetragen und rechtlich geprüft werden.")
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showImpressumDialog = false }) { Text("Schließen") }
                }
            )
        }
        if (showAllSafetyEventsDialog) {
            AlertDialog(
                onDismissRequest = { showAllSafetyEventsDialog = false },
                title = { Text("Sicherheitsverlauf") },
                text = {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (allSafetyEvents.isEmpty()) {
                            Text("Noch keine Sicherheitsmeldungen vorhanden.", color = Muted)
                        } else {
                            allSafetyEvents.forEach { entry ->
                                val parts = entry.split("|", limit = 2)
                                val timestamp = parts.firstOrNull()?.toLongOrNull()
                                val message = parts.getOrNull(1).orEmpty()
                                Row(verticalAlignment = Alignment.Top) {
                                    Text("●", color = if (message.startsWith("WARNUNG") || message.contains("unterbrochen")) WarningRed else Mint)
                                    Column(modifier = Modifier.weight(1f).padding(start = 9.dp)) {
                                        Text(message, color = Ink, fontWeight = FontWeight.SemiBold)
                                        if (timestamp != null) {
                                            Text(
                                                java.text.SimpleDateFormat("dd.MM.yyyy, HH:mm:ss", java.util.Locale.GERMANY).format(java.util.Date(timestamp)),
                                                color = Muted,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showAllSafetyEventsDialog = false }) { Text("Schließen") }
                }
            )
        }
        if (showClearSafetyEventsDialog) {
            AlertDialog(
                onDismissRequest = { showClearSafetyEventsDialog = false },
                title = { Text("Meldungsverlauf löschen?") },
                text = { Text("Möchtest du alle gespeicherten Sicherheitsmeldungen auf diesem Gerät löschen?") },
                confirmButton = {
                    TextButton(onClick = {
                        activity.getSharedPreferences("safego_settings", android.content.Context.MODE_PRIVATE)
                            .edit().remove("safety_events").apply()
                        recentSafetyEvents = emptyList()
                        allSafetyEvents = emptyList()
                        showClearSafetyEventsDialog = false
                    }) { Text("Löschen", color = WarningRed) }
                },
                dismissButton = {
                    TextButton(onClick = { showClearSafetyEventsDialog = false }) { Text("Abbrechen") }
                }
            )
        }
        if (showContactDialog) {
            AlertDialog(
                onDismissRequest = { showContactDialog = false },
                title = { Text("Notfallkontakt") },
                text = {
                    Column {
                        Text("Telefonnummer mit Vorwahl eingeben, zum Beispiel +49 …")
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = contactDraft,
                            onValueChange = { contactDraft = it },
                            singleLine = true,
                            label = { Text("Telefonnummer") },
                            placeholder = { Text("+49 123 456789") }
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        contactNumber = contactDraft.trim()
                        activity.getSharedPreferences("safego_settings", android.content.Context.MODE_PRIVATE)
                            .edit().putString("emergency_contact", contactNumber).apply()
                        showContactDialog = false
                    }, enabled = contactDraft.trim().isNotEmpty()) { Text("Speichern") }
                },
                dismissButton = {
                    TextButton(onClick = { showContactDialog = false }) { Text("Abbrechen") }
                }
            )
        }
        if (showSosAlarmDialog) {
            AlertDialog(
                onDismissRequest = { },
                title = { Text("SOS-ALARM AKTIV") },
                text = { Text("Der Alarmton und die Vibration laufen. Tippe auf „Alarm stoppen“, um beides zu beenden.") },
                confirmButton = {
                    TextButton(onClick = {
                        activity.stopSosAlarm()
                        showSosAlarmDialog = false
                    }) { Text("Alarm stoppen") }
                }
            )
        }
        if (showSosDialog) {
            AlertDialog(
                onDismissRequest = { showSosDialog = false },
                title = { Text("Notruf 112") },
                text = { Text("Bei akuter Gefahr wähle 112. Du kannst deinen Notfallkontakt anrufen oder eine SMS mit deinem Standort vorbereiten. SAFEGO öffnet dafür die passende App; du bestätigst Anruf oder Versand selbst.") },
                confirmButton = {
                    Column(horizontalAlignment = Alignment.End) {
                        TextButton(onClick = {
                            showSosDialog = false
                            activity.startSosAlarm()
                            showSosAlarmDialog = true
                        }) { Text("SOS-Alarm starten") }
                        TextButton(onClick = {
                            showSosDialog = false
                            activity.openEmergencyDialer()
                        }) { Text("112 wählen") }
                        if (contactNumber.isNotBlank()) {
                            TextButton(onClick = {
                                showSosDialog = false
                                activity.openContactDialer(contactNumber)
                            }) { Text("Notfallkontakt anrufen") }
                            TextButton(onClick = {
                                if (!locationPermissionGranted) {
                                    showSosDialog = false
                                    locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                                } else {
                                    showSosDialog = false
                                    activity.prepareLocationSms(contactNumber) { }
                                }
                            }) { Text("Standort per SMS senden") }
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showSosDialog = false }) { Text("Abbrechen") }
                }
            )
        }
        if (showPremiumPopup) {
            AlertDialog(
                onDismissRequest = { showPremiumPopup = false },
                title = { Text("SAFEGO Family Premium") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Mehr Möglichkeiten für deine Familie – mit der erweiterten Familien-Standortfreigabe.")
                        Text("Monatlich: 4,99 €", fontWeight = FontWeight.SemiBold)
                        Text("Jährlich: 39,99 €", fontWeight = FontWeight.SemiBold)
                        Text("Das Abo wird über Google Play verwaltet. Die verfügbaren Funktionen und dein Abo-Status findest du im Bereich Familie.")
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        showPremiumPopup = false
                        selectedTab = 1
                    }) { Text("Angebot ansehen") }
                },
                dismissButton = {
                    TextButton(onClick = { showPremiumPopup = false }) { Text("Später") }
                }
            )
        }
        Scaffold(
            containerColor = Navy,
            bottomBar = {
                Surface(color = Color.White, shadowElevation = 10.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(72.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        @Composable
                        fun SafeGoNavItem(index: Int, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
                            val selected = selectedTab == index
                            Column(
                                modifier = Modifier.weight(1f).fillMaxHeight()
                                    .clickable { selectedTab = index }
                                    .padding(vertical = 7.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(icon, contentDescription = label, tint = if (selected) Blue else Muted, modifier = Modifier.size(23.dp))
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(label, color = if (selected) Blue else Muted, fontSize = 10.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                            }
                        }
                        SafeGoNavItem(0, "Start", Icons.Filled.Home)
                        SafeGoNavItem(1, "Familie", Icons.Filled.Group)
                        SafeGoNavItem(2, "Unterwegs", Icons.Filled.Explore)
                        SafeGoNavItem(3, "Mehr", Icons.Filled.MoreHoriz)
                        SafeGoNavItem(4, "Check", Icons.Filled.Shield)
                    }
                }
            }
        ) { scaffoldPadding ->
          Box(modifier = Modifier.fillMaxSize().padding(scaffoldPadding)) {
          Surface(modifier = Modifier.fillMaxSize(), color = Navy) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFF2F8FF), Color(0xFFEAF5FF))))
                    .padding(horizontal = 20.dp, vertical = 22.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Image(painter = painterResource(id = R.drawable.safego_logo), contentDescription = "SAFEGO Logo", modifier = Modifier.size(58.dp))
                    Column(modifier = Modifier.padding(start = 12.dp)) {
                        Text("SAFEGO", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp)
                        Text("SICHER UNTERWEGS. ZUSAMMEN.", color = Muted, fontSize = 10.sp, letterSpacing = 1.sp)
                    }
                }

                Spacer(modifier = Modifier.height(28.dp))
                Box(
                    modifier = Modifier
                        .background(SoftBlue, RoundedCornerShape(30.dp))
                        .padding(horizontal = 34.dp, vertical = 22.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Shield,
                        contentDescription = "SAFEGO Schutzschild",
                        tint = if (activity.protectionEnabled) Mint else Blue,
                        modifier = Modifier.size(92.dp)
                    )
                }
                Spacer(modifier = Modifier.height(24.dp))
                Text("Schön, dass du da bist!", color = Ink, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                Text("Dein Begleiter für unterwegs.", color = Muted, fontSize = 16.sp)
                Spacer(modifier = Modifier.height(30.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = CardWhite)
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Shield, contentDescription = null, tint = Blue)
                            Text("  Sicherheitsstatus", color = Ink, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            when {
                                !activity.protectionEnabled -> "Schutzmodus ausgeschaltet"
                                activity.serviceRunning -> "SAFEGO-Dienst ist aktiv"
                                else -> "Schutzmodus ist nicht aktiv"
                            },
                            color = if (activity.serviceRunning) Mint else Ink,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            when {
                                !activity.stepSensorAvailable -> "Dieses Gerät meldet keinen kompatiblen Schritt-Sensor."
                                !activity.protectionEnabled -> "Aktiviere SAFEGO. Die App fragt nach den nötigen Berechtigungen."
                                !activity.serviceRunning -> "Der Schutzdienst wurde noch nicht bestätigt. Bitte warte kurz oder schalte den Schutzmodus erneut ein."
                                else -> "Der Hintergrunddienst läuft. Die SAFEGO-Mitteilung sollte in deiner Statusleiste sichtbar sein."
                            },
                            color = Muted, fontSize = 13.sp, lineHeight = 19.sp
                        )
                        if (permissionDenied) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("SAFEGO benötigt die Bewegungs- und Mitteilungsberechtigungen, damit der Hintergrundschutz zuverlässig angezeigt werden kann.", color = Color(0xFFFFB4AB), fontSize = 12.sp)
                        }
                    }
                }

                if (selectedTab == 0) {
                    Spacer(modifier = Modifier.height(18.dp))
                    Text("Wichtige Funktionen", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(10.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { selectedTab = 1 },
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = CardWhite)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Group, contentDescription = null, tint = Mint, modifier = Modifier.size(28.dp))
                            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                                Text("Familie & Standortfreigabe", color = Ink, fontWeight = FontWeight.Bold)
                                Text(if (familySharingUi) "Familienfreigabe eingeschaltet" else "Familienbereich öffnen und Freigabe verwalten", color = Muted, fontSize = 12.sp)
                            }
                            Text("›", color = Blue, fontSize = 25.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { selectedTab = 2 },
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = CardWhite)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Explore, contentDescription = null, tint = Blue, modifier = Modifier.size(28.dp))
                            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                                Text("Unterwegs & GPS-Schutz", color = Ink, fontWeight = FontWeight.Bold)
                                Text(when (gpsUiState) {
                                    "stable" -> "Standortsignal stabil"
                                    "lost", "disabled", "permission" -> "Standort prüfen – Aufmerksamkeit erforderlich"
                                    else -> "Schutz unterwegs und GPS-Status öffnen"
                                }, color = Muted, fontSize = 12.sp)
                            }
                            Text("›", color = Blue, fontSize = 25.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { selectedTab = 4 },
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = CardWhite)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Shield, contentDescription = null, tint = Mint, modifier = Modifier.size(28.dp))
                            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                                Text("Sicherheitscheck", color = Ink, fontWeight = FontWeight.Bold)
                                Text("Berechtigungen und Schutzfunktionen prüfen", color = Muted, fontSize = 12.sp)
                            }
                            Text("›", color = Blue, fontSize = 25.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { selectedTab = 3 },
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = CardWhite)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.MoreHoriz, contentDescription = null, tint = Blue, modifier = Modifier.size(28.dp))
                            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                                Text("Einstellungen & Notfallkontakt", color = Ink, fontWeight = FontWeight.Bold)
                                Text("Kontakt, Warnanzeige und App-Einstellungen", color = Muted, fontSize = 12.sp)
                            }
                            Text("›", color = Blue, fontSize = 25.sp)
                        }
                    }
                }

                    Spacer(modifier = Modifier.height(12.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = CardWhite)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Group, contentDescription = null, tint = Mint)
                                Text("  Dein Notfallkontakt", color = Ink, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            }
                            if (contactNumber.isBlank()) {
                                Text("Noch kein Notfallkontakt gespeichert.", color = Muted, fontSize = 13.sp)
                            } else {
                                Text(contactNumber, color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                Text("Diese Nummer ist auf diesem Gerät hinterlegt.", color = Muted, fontSize = 12.sp)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { activity.openContactDialer(contactNumber) },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(14.dp)
                                    ) { Text("Anrufen") }
                                    OutlinedButton(
                                        onClick = {
                                            if (!locationPermissionGranted) {
                                                locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                                            } else {
                                                activity.prepareLocationSms(contactNumber) { }
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(14.dp)
                                    ) { Text("Standort-SMS") }
                                }
                            }
                            TextButton(
                                onClick = {
                                    contactDraft = contactNumber
                                    showContactDialog = true
                                }
                            ) { Text(if (contactNumber.isBlank()) "Notfallkontakt hinzufügen" else "Nummer ändern") }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = CardWhite)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Letzte Sicherheitsmeldungen", color = Ink, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                if (allSafetyEvents.size > 5) {
                                    TextButton(onClick = { showAllSafetyEventsDialog = true }) {
                                        Text("Alle anzeigen", fontSize = 11.sp)
                                    }
                                }
                            }
                            if (recentSafetyEvents.isEmpty()) {
                                Text("Noch keine Sicherheitsmeldungen vorhanden. Neue Hinweise erscheinen hier automatisch.", color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
                            } else {
                                recentSafetyEvents.forEach { entry ->
                                    val parts = entry.split("|", limit = 2)
                                    val timestamp = parts.firstOrNull()?.toLongOrNull()
                                    val message = parts.getOrNull(1).orEmpty()
                                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                                        Text("●", color = if (message.startsWith("WARNUNG") || message.contains("unterbrochen")) WarningRed else Mint, fontSize = 13.sp)
                                        Column(modifier = Modifier.weight(1f).padding(start = 9.dp)) {
                                            Text(message, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            if (timestamp != null) {
                                                Text(
                                                    java.text.SimpleDateFormat("dd.MM. HH:mm", java.util.Locale.GERMANY).format(java.util.Date(timestamp)),
                                                    color = Muted, fontSize = 10.sp
                                                )
                                            }
                                        }
                                    }
                                }
                                TextButton(
                                    onClick = { showClearSafetyEventsDialog = true },
                                    modifier = Modifier.align(Alignment.End)
                                ) { Text("Verlauf löschen", color = WarningRed, fontSize = 12.sp) }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                if (selectedTab == 4) {
                    val checkItems = listOf(
                        Triple("GPS / Standort", locationPermissionUi && gpsUiState == "stable", if (!locationPermissionUi) "Standortberechtigung fehlt" else when (gpsUiState) {
                            "stable" -> "Standortsignal stabil"
                            "recovering", "waiting" -> "Standort wird gesucht"
                            "disabled" -> "Standort am Handy ausgeschaltet"
                            "permission" -> "Standortberechtigung fehlt"
                            "lost" -> "Standortsignal unterbrochen"
                            else -> "Wird mit aktivem Schutzmodus geprüft"
                        }),
                        Triple("Familienfreigabe", familySharingUi, if (familySharingUi) "Freigabe eingeschaltet" else "Nicht eingeschaltet"),
                        Triple("Notfallkontakt", emergencyContactUi, if (emergencyContactUi) "Telefonnummer hinterlegt" else "Noch keine Nummer hinterlegt"),
                        Triple("Schutzdienst", activity.serviceRunning, if (activity.serviceRunning) "Läuft im Hintergrund" else "Nicht aktiv"),
                        Triple("Bewegungserkennung", motionPermissionUi && activity.stepSensorAvailable, when {
                            !activity.stepSensorAvailable -> "Kein kompatibler Schritt-Sensor"
                            !motionPermissionUi -> "Berechtigung fehlt"
                            else -> "Berechtigung vorhanden"
                        }),
                        Triple("Mitteilungen", notificationPermissionUi, if (notificationPermissionUi) "Berechtigung vorhanden" else "Berechtigung fehlt"),
                        Triple("Warnanzeige", overlayPermissionUi, if (overlayPermissionUi) "Einblenden erlaubt" else "Einblenden nicht erlaubt")
                    )
                    val readyCount = checkItems.count { it.second }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = CardWhite)
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Text("SAFEGO-Sicherheitscheck", color = Ink, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                Text("$readyCount/${checkItems.size} bereit", color = if (readyCount == checkItems.size) Mint else Blue, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            Text("Wichtige Funktionen und Berechtigungen auf einen Blick.", color = Muted, fontSize = 12.sp)
                            checkItems.forEach { item ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        when (item.first) {
                                            "GPS / Standort" -> selectedTab = 2
                                            "Familienfreigabe" -> selectedTab = 1
                                            "Notfallkontakt" -> {
                                                contactDraft = contactNumber
                                                showContactDialog = true
                                            }
                                            "Schutzdienst" -> selectedTab = 0
                                            "Bewegungserkennung" -> {
                                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                                                    activity.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED
                                                ) recognitionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                                                else selectedTab = 0
                                            }
                                            "Mitteilungen" -> {
                                                if (Build.VERSION.SDK_INT >= 33 &&
                                                    activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                                ) notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                                else selectedTab = 0
                                            }
                                            "Warnanzeige" -> {
                                                if (!Settings.canDrawOverlays(activity)) activity.openOverlayPermissionSettings()
                                                else selectedTab = 3
                                            }
                                        }
                                    }
                                ) {
                                    Text("●", color = if (item.second) Mint else Color(0xFFE0A12B), fontSize = 15.sp)
                                    Column(modifier = Modifier.weight(1f).padding(start = 9.dp)) {
                                        Text(item.first, color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text(item.third, color = Muted, fontSize = 11.sp)
                                    }
                                }
                            }
                            if (readyCount < checkItems.size) {
                                Text("Hinweis: Nicht aktivierte Funktionen kannst du in den Bereichen Familie, Unterwegs oder in den Android-App-Einstellungen einrichten.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                            } else {
                                Text("Alle angezeigten Berechtigungen und Funktionen sind bereit.", color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }


                if (selectedTab == 1) {
                FamilyLocationSection(activity)
                }
                Spacer(modifier = Modifier.height(16.dp))
                if (selectedTab == 0) {
                Button(
                    onClick = {
                        if (activity.protectionEnabled) {
                            activity.updateProtectionMode(false)
                        } else if (!locationPermissionGranted) {
                            locationLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            activity.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED
                        ) {
                            recognitionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                        } else if (Build.VERSION.SDK_INT >= 33 &&
                            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            activity.updateProtectionMode(true)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (activity.protectionEnabled) WarningRed else Blue)
                ) {
                    Text(if (activity.protectionEnabled) "Schutzmodus ausschalten" else "Schutzmodus einschalten", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(10.dp))
                }
                if (selectedTab == 3) {
                OutlinedButton(
                    onClick = {
                        contactDraft = contactNumber
                        showContactDialog = true
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(if (contactNumber.isBlank()) "Notfallkontakt festlegen" else "Notfallkontakt ändern")
                }
                }
                Spacer(modifier = Modifier.height(10.dp))
                if (selectedTab == 0) {
                Button(
                    onClick = { showSosDialog = true },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = WarningRed)
                ) {
                    Text("SOS – NOTRUF 112", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        if (contactNumber.isBlank()) {
                            contactDraft = contactNumber
                            showContactDialog = true
                        } else {
                            activity.openContactDialer(contactNumber)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(if (contactNumber.isBlank()) "Notfallkontakt hinterlegen" else "Notfallkontakt direkt anrufen")
                }
                }
                Spacer(modifier = Modifier.height(10.dp))
                if (selectedTab == 2) {
                Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = CardWhite)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Explore, contentDescription = null, tint = when (gpsUiState) { "stable" -> Mint; "disabled", "permission", "lost" -> WarningRed; else -> Blue })
                            Text("  GPS-Status", color = Ink, fontWeight = FontWeight.Bold)
                        }
                        Text(when (gpsUiState) {
                            "stable" -> "Standortsignal stabil"
                            "recovering" -> "Standortsignal wird wiederhergestellt …"
                            "lost" -> "Standortsignal fehlt oder ist zu ungenau"
                            "disabled" -> "Standort am Handy ist ausgeschaltet"
                            "permission" -> "Standortberechtigung fehlt"
                            "waiting" -> "Warte auf ein zuverlässiges GPS-Signal …"
                            else -> "Schutzmodus starten, um den GPS-Status zu sehen"
                        }, color = when (gpsUiState) { "stable" -> Mint; "disabled", "permission", "lost" -> WarningRed; else -> Ink }, fontWeight = FontWeight.SemiBold)
                        Text(when (gpsUiState) {
                            "stable" -> "SAFEGO erhält aktuell einen ausreichend genauen Standort."
                            "recovering" -> "Es werden mehrere stabile Standortmeldungen abgewartet. Die Umgebungsprüfung bleibt solange pausiert."
                            "lost" -> "Die Standortprüfung ist pausiert. Prüfe GPS und Standortberechtigung."
                            "disabled" -> "Aktiviere den Standortdienst in den Android-Einstellungen."
                            "permission" -> "Erlaube SAFEGO den Zugriff auf deinen Standort."
                            "waiting" -> "SAFEGO wartet auf eine aktuelle und ausreichend genaue Position."
                            else -> "Der GPS-Status wird angezeigt, sobald der Schutzmodus läuft."
                        }, color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { activity.openOverlayPermissionSettings() },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    enabled = !activity.overlayPermissionGranted,
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(if (activity.overlayPermissionGranted) "Einblenden erlaubt" else "Anzeige über anderen Apps erlauben")
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        if (locationPermissionGranted) {
                            locationStatus = "Standort wird gesucht …"
                            activity.fetchCurrentLocation { location ->
                                locationStatus = if (location != null) {
                                    "Standort gefunden: %.5f, %.5f (Genauigkeit ca. %.0f m)".format(
                                        java.util.Locale.GERMANY,
                                        location.latitude,
                                        location.longitude,
                                        location.accuracy
                                    )
                                } else {
                                    "Kein Standort gefunden. Bitte GPS/Standort am Handy einschalten und erneut versuchen."
                                }
                            }
                        } else {
                            locationLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(if (locationPermissionGranted) "Standort jetzt prüfen" else "Standort erlauben")
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    locationStatus,
                    color = if (locationStatus.startsWith("Standort gefunden")) Mint else Muted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.fillMaxWidth()
                )
                }
                Spacer(modifier = Modifier.height(8.dp))
                if (selectedTab == 3) {
                OutlinedButton(
                    onClick = { activity.openAppSettings() },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("App-Einstellungen öffnen (Akku)")
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { activity.testWarningOverlay() },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Warnanzeige testen")
                }
                Spacer(modifier = Modifier.height(10.dp))
                }
                if (selectedTab == 3) {
                OutlinedButton(
                    onClick = { showPrivacyDialog = true },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Datenschutz")
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { showImpressumDialog = true },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Impressum")
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    "Testversion: SAFEGO erkennt anhand von Kartendaten Straßen sowie eingetragene Kreuzungs- und Querungsstellen. Das ist keine Live-Verkehrsmessung und keine zuverlässige Gefahrenerkennung. GPS-Ausfall und unterbrochene Familienübertragung werden als Warnung gemeldet. Bitte immer selbst auf den Verkehr achten.",
                    color = Muted, fontSize = 11.sp, lineHeight = 16.sp
                )
                }
            }
          }
          Surface(
              modifier = Modifier
                  .align(Alignment.CenterEnd)
                  .padding(top = 90.dp)
                  .clickable { showPremiumPopup = true },
              color = Color(0xFF2878E8),
              shape = RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp),
              shadowElevation = 8.dp
          ) {
              Column(
                  modifier = Modifier.padding(horizontal = 9.dp, vertical = 13.dp),
                  horizontalAlignment = Alignment.CenterHorizontally
              ) {
                  Text("✦", color = Color(0xFFFFD76A), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                  Text("PRO", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
              }
          }
          }
        }
    }
}
