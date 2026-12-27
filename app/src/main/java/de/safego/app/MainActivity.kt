package de.safego.app

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity(), SensorEventListener {
    private lateinit var sensorManager: SensorManager
    private var stepSensor: Sensor? = null
    private val handler = Handler(Looper.getMainLooper())
    private val stopWalkingRunnable = Runnable { walkingDetected = false }

    var protectionEnabled by mutableStateOf(false)
        private set
    var walkingDetected by mutableStateOf(false)
        private set
    var stepSensorAvailable by mutableStateOf(false)
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        stepSensor = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
        stepSensorAvailable = stepSensor != null
        setContent { SafeGoScreen(this) }
    }

    fun updateProtectionMode(enabled: Boolean) {
        protectionEnabled = enabled
        if (enabled && hasRecognitionPermission()) startStepDetection() else stopStepDetection()
    }

    private fun hasRecognitionPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    private fun startStepDetection() {
        val sensor = stepSensor ?: return
        if (hasRecognitionPermission()) {
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    private fun stopStepDetection() {
        sensorManager.unregisterListener(this)
        handler.removeCallbacks(stopWalkingRunnable)
        walkingDetected = false
    }

    override fun onResume() {
        super.onResume()
        if (protectionEnabled) startStepDetection()
    }

    override fun onPause() {
        stopStepDetection()
        super.onPause()
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_STEP_DETECTOR) {
            walkingDetected = true
            handler.removeCallbacks(stopWalkingRunnable)
            handler.postDelayed(stopWalkingRunnable, 4000L)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

private val Navy = Color(0xFF101A2D)
private val Blue = Color(0xFF2677F5)
private val Mint = Color(0xFF52E0B5)
private val Muted = Color(0xFF9AA9C0)
private val WarningRed = Color(0xFFE5484D)

@Composable
private fun SafeGoScreen(activity: MainActivity) {
    var permissionDenied by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionDenied = !granted
        if (granted) activity.updateProtectionMode(true)
    }

    MaterialTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = Navy) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xFF172844), Navy, Color(0xFF0B1220))))
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.background(Blue, RoundedCornerShape(14.dp)).padding(10.dp)) {
                        Icon(Icons.Filled.Shield, contentDescription = null, tint = Color.White)
                    }
                    Column(modifier = Modifier.padding(start = 12.dp)) {
                        Text("SAFEGO", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp)
                        Text("DEIN BEGLEITER UNTERWEGS", color = Muted, fontSize = 10.sp, letterSpacing = 1.sp)
                    }
                }

                Spacer(modifier = Modifier.height(42.dp))
                Box(
                    modifier = Modifier.background(Color(0xFF1C3454), CircleShape).padding(28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.DirectionsWalk,
                        contentDescription = "Zu Fuß",
                        tint = if (activity.walkingDetected) Mint else Muted,
                        modifier = Modifier.height(76.dp)
                    )
                }
                Spacer(modifier = Modifier.height(24.dp))
                Text("Schau auf dich.", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Text("Wir achten mit auf den Weg.", color = Muted, fontSize = 16.sp)
                Spacer(modifier = Modifier.height(30.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1B2B43))
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Shield, contentDescription = null, tint = Mint)
                            Text("  Sicherheitsstatus", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            when {
                                !activity.protectionEnabled -> "Schutzmodus ausgeschaltet"
                                activity.walkingDetected -> "Du bist zu Fuß unterwegs"
                                else -> "Schutzmodus aktiv – keine Schritte erkannt"
                            },
                            color = if (activity.walkingDetected) Mint else Color.White,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            when {
                                !activity.stepSensorAvailable -> "Dieses Gerät meldet keinen kompatiblen Schritt-Sensor. Wir prüfen später eine Alternative."
                                !activity.protectionEnabled -> "Aktiviere SAFEGO. Beim ersten Start fragen wir nach der Berechtigung für Bewegungserkennung."
                                activity.walkingDetected -> "Schritte werden erkannt. Bleib aufmerksam und schau weiterhin auf den Verkehr."
                                else -> "Der Schritt-Sensor wartet auf Bewegung."
                            },
                            color = Muted, fontSize = 13.sp, lineHeight = 19.sp
                        )
                        if (permissionDenied) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Ohne Bewegungsberechtigung kann SAFEGO Schritte nicht erkennen. Du kannst sie in den Android-App-Einstellungen erlauben.", color = Color(0xFFFFB4AB), fontSize = 12.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.weight(1f))
                Button(
                    onClick = {
                        if (activity.protectionEnabled) {
                            activity.updateProtectionMode(false)
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            activity.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED
                        ) {
                            permissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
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
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    "Hinweis: Die Schritterkennung läuft in dieser Testversion nur, solange SAFEGO geöffnet ist. SAFEGO ersetzt keine eigene Aufmerksamkeit.",
                    color = Muted, fontSize = 11.sp, lineHeight = 16.sp
                )
            }
        }
    }
}