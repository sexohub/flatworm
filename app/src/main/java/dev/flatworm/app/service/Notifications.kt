package dev.flatworm.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.flatworm.app.MainActivity
import dev.flatworm.app.R
import dev.flatworm.app.opencode.OpenCodeServerStatus

object Notifications {
    const val CHANNEL_SERVICE = "flatworm_service"
    const val SERVICE_NOTIFICATION_ID = 1024

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_SERVICE,
            context.getString(R.string.channel_service_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.channel_service_desc)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    fun serviceTitle(phase: ServicePhase): String = when (phase) {
        ServicePhase.STOPPED -> "Detenido"
        ServicePhase.STARTING -> "Preparando…"
        ServicePhase.WAITING -> "En espera"
        ServicePhase.ACTIVE -> "Activo"
        ServicePhase.ERROR -> "Error"
    }

    fun buildServiceNotification(
        context: Context,
        status: ServiceStatus,
        serverStatus: OpenCodeServerStatus? = null,
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val checkIntent = PendingIntent.getService(
            context,
            1,
            Intent(context, FlatwormForegroundService::class.java)
                .setAction(FlatwormForegroundService.ACTION_CHECK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val appName = context.getString(R.string.app_name)
        val serverLine = serverStatus?.notificationLine()
        val contentText = serverLine ?: status.message
        val bigText = if (serverLine != null) "${status.message}\n$serverLine" else status.message
        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_flatworm)
            .setContentTitle("$appName · ${serviceTitle(status.phase)}")
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Comprobar", checkIntent)
            .build()
    }
}
