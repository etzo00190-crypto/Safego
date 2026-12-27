package de.safego.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class SafeGoBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences("safego_settings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("protection_enabled", false)) return

        val manager = context.getSystemService(NotificationManager::class.java)
        val channelId = "safego_restart"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "SAFEGO Neustart", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val openApp = PendingIntent.getActivity(
            context, 2001, Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }.setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("SAFEGO wieder einschalten")
            .setContentText("Tippe hier, um deinen Schutzmodus nach dem Neustart fortzusetzen.")
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        manager.notify(2001, notification)
    }
}
