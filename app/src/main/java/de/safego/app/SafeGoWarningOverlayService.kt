package de.safego.app

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Color
import android.view.ViewGroup

class SafeGoWarningOverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var overlayView: LinearLayout? = null
    private val handler = Handler(Looper.getMainLooper())
    private var flashOn = false
    private var toneGenerator: ToneGenerator? = null
    private var activeVibrator: Vibrator? = null
    private val flashRunnable = object : Runnable {
        override fun run() {
            val panel = overlayView ?: return
            flashOn = !flashOn
            panel.setBackgroundColor(if (flashOn) Color.argb(245, 220, 20, 35) else Color.argb(238, 95, 10, 20))
            handler.postDelayed(this, 450L)
        }
    }
    private val removeOverlay = Runnable { hideOverlay() }

    override fun onCreate() {
        AppLanguage.initialize(this)
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!showOverlay(intent)) {
            stopSelf()
            return START_NOT_STICKY
        }
        handler.removeCallbacks(removeOverlay)
        handler.removeCallbacks(flashRunnable)
        handler.post(flashRunnable)
        playWarningSignal()
        handler.postDelayed(removeOverlay, 6000L)
        return START_NOT_STICKY
    }

    private fun playWarningSignal() {
        try {
            toneGenerator?.release()
            toneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 85).also {
                it.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 1200)
            }
        } catch (_: Exception) { }
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as Vibrator
            }
            activeVibrator = vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 350, 180, 350, 180, 550), -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(longArrayOf(0, 350, 180, 350, 180, 550), -1)
            }
        } catch (_: Exception) { }
    }

    private fun showOverlay(intent: Intent?): Boolean {
        if (overlayView != null) return true
        val density = resources.displayMetrics.density
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((20 * density).toInt(), (18 * density).toInt(), (20 * density).toInt(), (14 * density).toInt())
            setBackgroundColor(Color.argb(238, 190, 25, 35))
        }
        val title = TextView(this).apply {
            text = AppLanguage.text("⚠ SAFEGO – ACHTUNG!")
            setTextColor(Color.WHITE)
            textSize = 25f
            gravity = Gravity.CENTER
        }
        val warningText = intent?.getStringExtra("warning_message")
            ?: AppLanguage.text("Kartierte Straße in der Nähe erkannt. Bitte aufmerksam bleiben.")
        val message = TextView(this).apply {
            text = AppLanguage.text(warningText)
            setTextColor(Color.WHITE)
            textSize = 17f
            gravity = Gravity.CENTER
            setPadding(0, (8 * density).toInt(), 0, (10 * density).toInt())
        }
        val close = Button(this).apply {
            text = AppLanguage.text("Schließen")
            setOnClickListener { hideOverlay() }
        }
        panel.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        panel.addView(message, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        panel.addView(close, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        overlayView = panel
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP
            y = (36 * density).toInt()
        }
        return try {
            windowManager?.addView(panel, params)
            true
        } catch (_: Exception) {
            overlayView = null
            false
        }
    }

    private fun hideOverlay() {
        handler.removeCallbacks(removeOverlay)
        handler.removeCallbacks(flashRunnable)
        overlayView?.let { view ->
            try { windowManager?.removeView(view) } catch (_: Exception) { }
        }
        overlayView = null
        try {
            toneGenerator?.stopTone()
            toneGenerator?.release()
        } catch (_: Exception) { }
        toneGenerator = null
        try { activeVibrator?.cancel() } catch (_: Exception) { }
        activeVibrator = null
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(removeOverlay)
        handler.removeCallbacks(flashRunnable)
        overlayView?.let { try { windowManager?.removeView(it) } catch (_: Exception) { } }
        overlayView = null
        try { toneGenerator?.release() } catch (_: Exception) { }
        toneGenerator = null
        try { activeVibrator?.cancel() } catch (_: Exception) { }
        activeVibrator = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}