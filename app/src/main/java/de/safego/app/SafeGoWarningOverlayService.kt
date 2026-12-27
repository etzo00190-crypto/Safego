package de.safego.app

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
    private val removeOverlay = Runnable { hideOverlay() }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        showOverlay()
        handler.removeCallbacks(removeOverlay)
        handler.postDelayed(removeOverlay, 4500L)
        return START_NOT_STICKY
    }

    private fun showOverlay() {
        if (overlayView != null) return

        val density = resources.displayMetrics.density
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((20 * density).toInt(), (18 * density).toInt(), (20 * density).toInt(), (14 * density).toInt())
            setBackgroundColor(Color.argb(238, 190, 25, 35))
        }

        val title = TextView(this).apply {
            text = "⚠ SAFEGO – ACHTUNG!"
            setTextColor(Color.WHITE)
            textSize = 25f
            gravity = Gravity.CENTER
        }
        val message = TextView(this).apply {
            text = "Bitte kurz stehen bleiben und auf den Weg achten."
            setTextColor(Color.WHITE)
            textSize = 17f
            gravity = Gravity.CENTER
            setPadding(0, (8 * density).toInt(), 0, (10 * density).toInt())
        }
        val close = Button(this).apply {
            text = "Schließen"
            setOnClickListener { hideOverlay() }
        }

        panel.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        panel.addView(message, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        panel.addView(close, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        overlayView = panel

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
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

        try {
            windowManager?.addView(panel, params)
        } catch (_: Exception) {
            overlayView = null
            stopSelf()
        }
    }

    private fun hideOverlay() {
        handler.removeCallbacks(removeOverlay)
        overlayView?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(removeOverlay)
        overlayView?.let {
            try { windowManager?.removeView(it) } catch (_: Exception) { }
        }
        overlayView = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
