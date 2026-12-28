package de.safego.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

class SafeGoProtectionService : Service(), SensorEventListener, LocationListener {
    private lateinit var sensorManager: SensorManager
    private lateinit var locationManager: LocationManager
    private var stepSensor: Sensor? = null
    @Volatile private var walking = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val walkingTimeout = Runnable {
        walking = false
        updateNotification(AppLanguage.text("Schutzmodus bleibt aktiv – keine Schritte erkannt"))
    }
    @Volatile private var latestLocation: Location? = null
    private var locationStartedAt = 0L
    private var lastLocationRestartAt = 0L
    private var locationWarningShown = false
    private fun recordSafetyEvent(message: String) {
        val prefs = getSharedPreferences("safego_settings", Context.MODE_PRIVATE)
        val old = prefs.getString("safety_events", "") ?: ""
        val entry = "${System.currentTimeMillis()}|${message.replace("|", " ")}"
        val updated = (listOf(entry) + old.lines().filter { it.isNotBlank() }).take(50).joinToString("\n")
        prefs.edit().putString("safety_events", updated).apply()
    }

    private fun setGpsStatus(value: String) {
        val prefs = getSharedPreferences("safego_settings", Context.MODE_PRIVATE)
        val previous = prefs.getString("gps_status", "inactive") ?: "inactive"
        prefs.edit().putString("gps_status", value).apply()
        if (previous != value) {
            when (value) {
                "lost", "disabled" -> recordSafetyEvent("Standortsignal unterbrochen")
                "stable" -> if (previous == "lost" || previous == "disabled" || previous == "recovering") {
                    recordSafetyEvent("Standortsignal wieder stabil")
                }
            }
        }
    }
    private var recoveryFixCount = 0
    private var lastRecoveryFixAt = 0L
    private val locationWatchdog = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val location = latestLocation
            val preciseGpsStale = if (location == null) {
                now - locationStartedAt > 30000L
            } else {
                now - location.time > 30000L || location.accuracy > 50f
            }
            val sharingEnabled = getSharedPreferences("safego_settings", Context.MODE_PRIVATE)
                .getBoolean("family_sharing_enabled", false)
            val familyLocationStale = location == null ||
                now - location.time > 120000L || location.accuracy > 10000f
            val stale = preciseGpsStale
            // If Android stops delivering callbacks while the child is in the
            // background, re-register location providers periodically. This is
            // especially important for family sharing when the phone is still.
            if (sharingEnabled && familyLocationStale && now - lastLocationRestartAt >= 60000L) {
                lastLocationRestartAt = now
                try { locationManager.removeUpdates(this@SafeGoProtectionService) } catch (_: Exception) { }
                locationStartedAt = now
                startLocationUpdates()
            }
            if (stale && !locationWarningShown) {
                setGpsStatus("lost")
                locationWarningShown = true
                recoveryFixCount = 0
                lastRecoveryFixAt = 0L
                if (!sharingEnabled || familyLocationStale) latestLocation = null
                val prefs = getSharedPreferences("safego_settings", Context.MODE_PRIVATE)
                if (sharingEnabled && familyLocationStale) {
                    // A coarse but recent network location is still valid for family sharing.
                    prefs.edit()
                        .putString("family_connection_state", "lost")
                        .putString("family_last_upload_error", AppLanguage.text("Keine aktuelle Standortposition verfügbar. SafeguardX wartet auf GPS oder Netzwerkstandort."))
                        .apply()
                    familyConnectionLost = true
                    mainHandler.removeCallbacks(familyUploadRetry)
                    mainHandler.postDelayed(familyUploadRetry, 10000L)
                }
                updateNotification(AppLanguage.text("Standortsignal fehlt oder ist zu ungenau – Standortübertragung pausiert"))
            }
            mainHandler.postDelayed(this, 10000L)
        }
    }
    private var lastRoadCheck = 0L
    private var lastFamilyUploadAt = 0L
    @Volatile private var familyConnectionLost = false
    @Volatile private var familyUploadInProgress = false
    @Volatile private var familyRetryDelay = 15000L
    private val familyUploadRetry = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences("safego_settings", Context.MODE_PRIVATE)
            if (!prefs.getBoolean("family_sharing_enabled", false)) return
            val location = latestLocation
            if (location == null || System.currentTimeMillis() - location.time > 120000L ||
                location.accuracy > 10000f) {
                mainHandler.postDelayed(this, 10000L)
                return
            }
            uploadFamilyLocation(location)
        }
    }
    private var lastWarning = 0L
    private val worker = Executors.newSingleThreadExecutor()

    override fun onCreate() {
        AppLanguage.initialize(this)
        super.onCreate()
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        stepSensor = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val prefs = getSharedPreferences("safego_settings", Context.MODE_PRIVATE)
        val familySharingOnly = prefs.getBoolean("family_sharing_enabled", false) &&
            !prefs.getBoolean("protection_enabled", false)
        startForeground(NOTIFICATION_ID, buildNotification(
            if (familySharingOnly) "Familien-Standortfreigabe ist aktiv" else "Schutzmodus ist aktiv"
        ))
        // The foreground service itself is running even if the optional motion
        // sensor is missing or Android refuses its registration. Do not stop
        // location monitoring or make the whole protection mode switch off.
        isRunning = true
        val sensor = stepSensor
        if (familySharingOnly) {
            // Family-location-only mode: keep the foreground service alive.
        } else if (sensor == null) {
            updateNotification(
                if (prefs.getBoolean("family_sharing_enabled", false))
                    AppLanguage.text("Standortfreigabe aktiv – Bewegungssensor nicht verfügbar")
                else
                    AppLanguage.text("Schutzdienst läuft – Bewegungssensor nicht verfügbar")
            )
        } else {
            val registered = sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            if (!registered) {
                updateNotification(
                    if (prefs.getBoolean("family_sharing_enabled", false))
                        AppLanguage.text("Standortfreigabe aktiv – Bewegungserkennung nicht verfügbar")
                    else
                        AppLanguage.text("Schutzdienst läuft – Bewegungserkennung nicht verfügbar")
                )
            }
        }
        setGpsStatus("waiting")
        locationStartedAt = System.currentTimeMillis()
        mainHandler.removeCallbacks(locationWatchdog)
        mainHandler.postDelayed(locationWatchdog, 10000L)
        startLocationUpdates()
        if (prefs.getBoolean("family_sharing_enabled", false)) {
            prefs.edit()
                .putString("family_connection_state", "connecting")
                .remove("family_last_upload_error")
                .apply()
            mainHandler.removeCallbacks(familyUploadRetry)
            mainHandler.postDelayed(familyUploadRetry, 1000L)
        }
        return START_STICKY
    }

    private fun startLocationUpdates() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            setGpsStatus("permission")
            updateNotification(AppLanguage.text("Standortberechtigung fehlt – bitte SafeguardX öffnen"))
            return
        }
        try {
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { locationManager.isProviderEnabled(it) }
            providers.forEach { provider ->
                locationManager.requestLocationUpdates(provider, 15000L, 0f, this, Looper.getMainLooper())
                locationManager.getLastKnownLocation(provider)?.let { onLocationChanged(it) }
            }
            if (providers.isEmpty()) { setGpsStatus("disabled"); updateNotification(AppLanguage.text("Standort am Handy ist ausgeschaltet")) }
        } catch (_: SecurityException) {
            updateNotification(AppLanguage.text("Standortzugriff nicht möglich"))
        }
    }

    override fun onLocationChanged(location: Location) {
        val now = System.currentTimeMillis()
        val familyPrefs = getSharedPreferences("safego_settings", Context.MODE_PRIVATE)
        val sharingEnabled = familyPrefs.getBoolean("family_sharing_enabled", false)
        // Family location may come from Android's network/coarse provider. Do not
        // discard it merely because it is less precise than the protection GPS.
        val familyLocationUsable = location.accuracy <= 10000f && now - location.time in 0L..120000L
        if (sharingEnabled && familyLocationUsable) {
            latestLocation = location
            if (now - lastFamilyUploadAt >= 15000L) {
                lastFamilyUploadAt = now
                uploadFamilyLocation(location)
            }
        }

        val freshAndUsable = location.accuracy <= 50f && now - location.time in 0L..30000L
        if (!freshAndUsable) {
            if (locationWarningShown) {
                recoveryFixCount = 0
                lastRecoveryFixAt = 0L
            }
            return
        }

        latestLocation = location
        setGpsStatus(if (locationWarningShown) "recovering" else "stable")
        if (locationWarningShown) {
            if (now - lastRecoveryFixAt >= 3000L) {
                recoveryFixCount++
                lastRecoveryFixAt = now
            }
            if (recoveryFixCount >= 2) {
                locationWarningShown = false
                recoveryFixCount = 0
                lastRecoveryFixAt = 0L
                setGpsStatus("stable")
                updateNotification(AppLanguage.text("Standortsignal stabil – SafeguardX prüft weiter"))
            } else {
                setGpsStatus("recovering")
                updateNotification(AppLanguage.text("Standortsignal wird geprüft – bitte kurz warten"))
            }
        }
        if (walking && !locationWarningShown) checkNearbyRoad(location)
    }

    override fun onProviderDisabled(provider: String) {
        latestLocation = null
        if (!locationWarningShown) {
            locationWarningShown = true
            recoveryFixCount = 0
            lastRecoveryFixAt = 0L
            setGpsStatus("disabled")
            updateNotification(AppLanguage.text("Standortanbieter deaktiviert – Umgebungsprüfung pausiert"))
        }
    }

    override fun onProviderEnabled(provider: String) {
        locationStartedAt = System.currentTimeMillis()
        recoveryFixCount = 0
        lastRecoveryFixAt = 0L
        setGpsStatus("waiting")
        updateNotification(AppLanguage.text("Standortanbieter verfügbar – SafeguardX wartet auf stabiles Signal"))
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_STEP_DETECTOR) {
            walking = true
            mainHandler.removeCallbacks(walkingTimeout)
            mainHandler.postDelayed(walkingTimeout, 8000L)
            updateNotification(AppLanguage.text("Gehen erkannt – SafeguardX prüft die Umgebung"))
            latestLocation?.let { checkNearbyRoad(it) }
        }
    }

    private fun uploadFamilyLocation(location: Location) {
        if (familyUploadInProgress) return
        val prefs = getSharedPreferences("safego_settings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("family_sharing_enabled", false)) return
        familyUploadInProgress = true
        if (!familyConnectionLost) prefs.edit().putString("family_connection_state", "connecting").apply()
        worker.execute {
            var uploaded = false
            var uploadError = "Unbekannter Übertragungsfehler"
            try {
                val token = SafeGoTokenStore.get(this, "supabase_access_token")
                    ?: throw IllegalStateException("SafeguardX-Sitzung fehlt. Bitte das Kinderkonto erneut anmelden.")
                val uploadSucceeded = SafeGoBackend.withFreshSession(this, token) { freshToken ->
                    SafeGoBackend.updateLocation(freshToken, location.latitude, location.longitude, location.accuracy)
                }
                if (!uploadSucceeded) {
                    throw IllegalStateException("Standortfreigabe serverseitig deaktiviert")
                }
                uploaded = true
            } catch (error: Exception) {
                uploaded = false
                uploadError = error.message?.take(240) ?: error.javaClass.simpleName
            } finally {
                familyUploadInProgress = false
                if (uploaded) {
                    prefs.edit()
                        .putString("family_connection_state", "connected")
                        .putLong("family_last_upload_at", System.currentTimeMillis())
                        .remove("family_last_upload_error")
                        .apply()
                    familyRetryDelay = 15000L
                    mainHandler.removeCallbacks(familyUploadRetry)
                    if (familyConnectionLost) {
                        familyConnectionLost = false
                        recordSafetyEvent("Familienverbindung wiederhergestellt")
                        updateNotification(AppLanguage.text("Familienverbindung wiederhergestellt – Standort wird übertragen"))
                    } else {
                        updateNotification(AppLanguage.text("Standortfreigabe verbunden – Standort wird übertragen"))
                    }
                } else if (getSharedPreferences("safego_settings", Context.MODE_PRIVATE)
                        .getBoolean("family_sharing_enabled", false)) {
                    prefs.edit()
                        .putString("family_connection_state", "lost")
                        .putString("family_last_upload_error", uploadError)
                        .apply()
                    if (!familyConnectionLost) {
                        familyConnectionLost = true
                        recordSafetyEvent("WARNUNG: Familienverbindung unterbrochen")
                        updateNotification(AppLanguage.text("WARNUNG: Familienverbindung unterbrochen – Standort wird nicht übertragen"))
                    }
                    mainHandler.removeCallbacks(familyUploadRetry)
                    mainHandler.postDelayed(familyUploadRetry, familyRetryDelay)
                    familyRetryDelay = (familyRetryDelay * 2L).coerceAtMost(300000L)
                }
            }
        }
    }

    private fun checkNearbyRoad(location: Location) {
        val now = System.currentTimeMillis()
        if (!walking || now - lastRoadCheck < 30000L || location.accuracy > 25f || now - location.time > 30000L) return
        lastRoadCheck = now
        worker.execute {
            try {
                val query = "[out:json];(way(around:20,${location.latitude},${location.longitude})[highway~\"^(motorway|trunk|primary|secondary|tertiary|residential|living_street)$\"];node(around:25,${location.latitude},${location.longitude})[highway~\"^(traffic_signals|crossing)$\"];);out center;"
                val encoded = URLEncoder.encode(query, "UTF-8")
                val connection = (URL("https://overpass-api.de/api/interpreter?data=$encoded").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "SafeguardX-Android/1.0")
                }
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()
                val elements = JSONObject(body).optJSONArray("elements")
                if (elements != null && elements.length() > 0) {
                    var busyRoad = false
                    var crossingOrSignal = false
                    var mappedRoad = false
                    for (i in 0 until elements.length()) {
                        val item = elements.optJSONObject(i) ?: continue
                        val tags = item.optJSONObject("tags") ?: continue
                        val highway = tags.optString("highway")
                        if (item.optString("type") == "node" && (highway == "crossing" || highway == "traffic_signals")) {
                            crossingOrSignal = true
                        } else if (highway.isNotBlank()) {
                            mappedRoad = true
                            if (highway in setOf("motorway", "trunk", "primary", "secondary")) busyRoad = true
                        }
                    }
                    val warning = when {
                        crossingOrSignal -> "Kreuzung oder Querungsstelle in der Nähe – bitte besonders aufmerksam sein."
                        busyRoad -> "Größere Straße in der Nähe erkannt – bitte auf den Verkehr achten."
                        mappedRoad -> "Kartierte Straße in der Nähe erkannt – bitte aufmerksam bleiben."
                        else -> null
                    }
                    if (warning != null) {
                        val checkTime = System.currentTimeMillis()
                        if (checkTime - lastWarning > 60000L && walking && Settings.canDrawOverlays(this)) {
                            lastWarning = checkTime
                            recordSafetyEvent("Verkehrshinweis: $warning")
                            updateNotification(AppLanguage.text("Verkehrshinweis: $warning"))
                            startService(Intent(this, SafeGoWarningOverlayService::class.java).putExtra("warning_message", warning))
                        } else if (walking) {
                            updateNotification(AppLanguage.text("Verkehrshinweis: $warning"))
                        }
                    }
                }
            } catch (_: Exception) {
                updateNotification(AppLanguage.text("Umgebungsprüfung gerade nicht verfügbar"))
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onDestroy() {
        isRunning = false
        mainHandler.removeCallbacks(walkingTimeout)
        mainHandler.removeCallbacks(locationWatchdog)
        mainHandler.removeCallbacks(familyUploadRetry)
        sensorManager.unregisterListener(this)
        try { locationManager.removeUpdates(this) } catch (_: Exception) { }
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, AppLanguage.text("SafeguardX Schutzmodus"), NotificationManager.IMPORTANCE_LOW).apply {
                description = AppLanguage.text("Zeigt an, dass SafeguardX im Hintergrund aktiv ist.")
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID) else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val openApp = PendingIntent.getActivity(
            this,
            1002,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val prefs = getSharedPreferences("safego_settings", Context.MODE_PRIVATE)
        val protectionEnabled = prefs.getBoolean("protection_enabled", false)
        val sharingEnabled = prefs.getBoolean("family_sharing_enabled", false)
        val status = when {
            protectionEnabled && sharingEnabled -> AppLanguage.text("Schutzmodus aktiv · Standortfreigabe aktiv")
            protectionEnabled -> AppLanguage.text("Schutzmodus aktiv")
            sharingEnabled -> AppLanguage.text("Standortfreigabe aktiv")
            else -> message
        }
        return builder.setContentTitle("SafeguardX")
            .setContentText(status)
            .setStyle(Notification.BigTextStyle().bigText("$status\n$message"))
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(message))
    }

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        const val ACTION_STOP = "de.safego.app.STOP_PROTECTION"
        private const val CHANNEL_ID = "safego_protection"
        private const val NOTIFICATION_ID = 1001
    }
}