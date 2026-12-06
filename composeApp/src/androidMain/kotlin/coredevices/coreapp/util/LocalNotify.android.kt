package coredevices.coreapp.util

import PlatformContext
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import co.touchlab.kermit.Logger
import coredevices.coreapp.MainActivity
import coredevices.util.R

private const val CHANNEL_ID = "app_notices"

actual fun notifyLocal(platformContext: PlatformContext, id: Int, title: String, message: String) {
    val context = platformContext.context
    val channel = NotificationChannel(
        CHANNEL_ID,
        "App notices",
        NotificationManager.IMPORTANCE_DEFAULT
    )
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(channel)

    val pendingIntentFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    } else {
        PendingIntent.FLAG_UPDATE_CURRENT
    }
    val contentIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java),
        pendingIntentFlags
    )

    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(title)
        .setContentText(message)
        // Gravel: the expanded notification carries the whole message.
        .setStyle(NotificationCompat.BigTextStyle().bigText(message))
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setContentIntent(contentIntent)
        .setAutoCancel(true)
        .build()
    try {
        manager.notify(id, notification)
    } catch (e: SecurityException) {
        Logger.withTag("LocalNotify").w(e) { "Notification blocked" }
    }
}

actual fun cancelNotifyLocal(platformContext: PlatformContext, id: Int) {
    // cancel() neither throws for an unknown id nor needs POST_NOTIFICATIONS,
    // so unlike notifyLocal there is no failure path to guard.
    platformContext.context.getSystemService(NotificationManager::class.java).cancel(id)
}
