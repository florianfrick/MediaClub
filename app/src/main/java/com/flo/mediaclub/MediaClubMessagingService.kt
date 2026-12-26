package com.flo.mediaclub

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Keeps the latest Firebase Installation ID (FID) cached for registration, and
 * shows foreground notification messages locally (background messages are shown
 * by the system).
 */
class MediaClubMessagingService : FirebaseMessagingService() {
    override fun onRegistered(installationId: String) {
        val fid = installationId.trim()
        if (fid.isNotEmpty()) {
            PushRegistrationStore.save(applicationContext, fid)
            PushRegistrationBridge.notifyRegistered(fid)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val notification = message.notification ?: return
        val body = notification.body?.takeIf { it.isNotBlank() } ?: return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val id = message.messageId?.hashCode() ?: System.currentTimeMillis().toInt()
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            NotificationTarget.applyExtras(this, message.data)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            id,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = notification.title?.takeIf { it.isNotBlank() } ?: "MediaClub"
        val builder = NotificationCompat.Builder(this, "mediaclub")
            .setSmallIcon(R.drawable.ic_stat_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
        NotificationManagerCompat.from(this).notify(id, builder.build())
    }
}
