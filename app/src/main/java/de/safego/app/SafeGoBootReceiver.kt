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
        AppLanguage.initialize(context)
        val action = intent?.action
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        val prefs = context.getSharedPreferences("safego_settings", Context.MODE_PRIVATE)
        val protectionEnabled = prefs.getBoolean("protection_enabled", false)
        val sharingEnabled = prefs.getBoolean("family_sharing_enabled", false)
        if (!protectionEnabled && !sharingEnabled) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val channelId = "safego_restart"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    AppLanguage.text("SAFEGO Neustart"),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = AppLanguage.text("Erinnert daran, SAFEGO nach einem Neustart wieder zu öffnen.")
                }
            )
        }

        val openApp = PendingIntent.getActivity(
            context,
            2001,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val message = when {
            protectionEnabled && sharingEnabled ->
                AppLanguage.text("Tippe hier, um SAFEGO zu öffnen und Schutzmodus sowie Familien-Standortfreigabe fortzusetzen.")
            sharingEnabled ->
                AppLanguage.text("Tippe hier, um SAFEGO zu öffnen und die aktive Familien-Standortfreigabe fortzusetzen.")
            else ->
                AppLanguage.text("Tippe hier, um SAFEGO zu öffnen und den Schutzmodus fortzusetzen.")
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }

        val notification = builder
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle(AppLanguage.text("SAFEGO nach Neustart öffnen"))
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()

        manager.notify(2001, notification)
    }
}
