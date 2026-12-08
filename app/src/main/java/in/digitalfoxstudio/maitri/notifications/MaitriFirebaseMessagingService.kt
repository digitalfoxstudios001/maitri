package \`in\`.digitalfoxstudio.maitri.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import \`in\`.digitalfoxstudio.maitri.MainActivity
import \`in\`.digitalfoxstudio.maitri.R

class MaitriFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        getSharedPreferences("maitri_push", Context.MODE_PRIVATE)
            .edit().putString("fcm_token", token).apply()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val kind = data["type"] ?: "message"
        val isCall = kind == "incoming_call"
        val title = message.notification?.title ?: data["title"]
            ?: if (isCall) "Incoming \${data["call_type"] ?: "voice"} call" else "Maitri"
        val body = message.notification?.body ?: data["body"]
            ?: if (isCall) (data["caller_name"] ?: "Someone") + " is calling you" else "You have a new notification"
        createChannels()
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("maitri_notification_type", kind)
            putExtra("maitri_call_id", data["call_id"])
        }
        val pending = PendingIntent.getActivity(
            this, (data["call_id"] ?: System.currentTimeMillis().toString()).hashCode(),
            openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, if (isCall) CALL_CHANNEL else SOCIAL_CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(!isCall)
            .setPriority(if (isCall) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(if (isCall) NotificationCompat.CATEGORY_CALL else NotificationCompat.CATEGORY_SOCIAL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        if (isCall) {
            builder.setOngoing(true)
                .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
                .setVibrate(longArrayOf(0, 700, 350, 700))
        }
        NotificationManagerCompat.from(this).notify(
            (data["call_id"] ?: System.currentTimeMillis().toString()).hashCode(), builder.build()
        )
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CALL_CHANNEL, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Voice and video call alerts"
                    setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), null)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 700, 350, 700)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                }
            )
            manager.createNotificationChannel(
                NotificationChannel(SOCIAL_CHANNEL, "Maitri notifications", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Chat and friend activity"
                }
            )
        }
    }

    companion object {
        const val CALL_CHANNEL = "maitri_incoming_calls"
        const val SOCIAL_CHANNEL = "maitri_social"
    }
}
