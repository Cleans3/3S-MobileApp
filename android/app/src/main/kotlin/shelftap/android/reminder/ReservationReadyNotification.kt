package shelftap.android.reminder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import shelftap.android.MainActivity
import shelftap.android.R
import shelftap.android.api.Reservation

/**
 * Posts a notification when a reserved book becomes `READY`, and when it reaches the holds shelf (the same notification, replaced). Own channel (`reservation_ready`), honoring the same
 * lock-screen title-hiding preference as [DueNotification].
 */
object ReservationReadyNotification {
    const val CHANNEL_ID = "reservation_ready"

    fun show(context: Context, reservation: Reservation, hideTitles: Boolean) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.notif_channel_ready), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            context,
            reservation.reservationId.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val staged = reservation.onHoldsShelf
        val body = context.getString(if (staged) R.string.notif_staged_body else R.string.notif_ready_body)
        fun builder() = android.app.Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open)
            .setAutoCancel(true)
        val full = builder()
            .setContentTitle(context.getString(if (staged) R.string.notif_staged_one else R.string.notif_ready_one, reservation.title))
            .setContentText(body)
        if (hideTitles) {
            val generic = builder()
                .setContentTitle(context.getString(R.string.notif_ready_public_title))
                .setContentText(body)
                .build()
            full.setVisibility(android.app.Notification.VISIBILITY_PRIVATE).setPublicVersion(generic)
        } else {
            full.setVisibility(android.app.Notification.VISIBILITY_PUBLIC)
        }
        manager.notify(reservation.reservationId.hashCode(), full.build())
    }
}
