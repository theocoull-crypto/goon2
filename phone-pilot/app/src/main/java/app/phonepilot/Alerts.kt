package app.phonepilot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.phonepilot.ui.MainActivity

/** The app's one notification: quiet while Claude works, with a sound when it needs the user or is finished. */
class Alerts(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(WORKING, context.getString(R.string.channel_working), NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(ATTENTION, context.getString(R.string.channel_attention), NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
    }

    fun showWorking() = show(
        builder(WORKING, R.string.alert_working, context.getString(R.string.alert_working_text))
            .setOngoing(true)
            .addAction(R.drawable.ic_stop, context.getString(R.string.stop), stopIntent()),
    )

    fun showQuestion(text: String) = show(
        builder(ATTENTION, R.string.alert_question, text)
            .setOngoing(true)
            .addAction(R.drawable.ic_stop, context.getString(R.string.stop), stopIntent()),
    )

    fun showFinished(text: String) = show(builder(ATTENTION, R.string.alert_finished, text).setAutoCancel(true))

    fun showProblem(text: String) = show(builder(ATTENTION, R.string.alert_problem, text).setAutoCancel(true))

    fun clear() = manager.cancel(ID)

    /** Removes what is left of a task that was cut off because the app itself was. Results stay until they are read. */
    fun clearUnfinished() {
        if (manager.activeNotifications.any { it.id == ID && it.isOngoing }) clear()
    }

    // Without the permission Android drops the notification, which is what a user who declined it wants.
    private fun show(builder: NotificationCompat.Builder) = manager.notify(ID, builder.build())

    private fun builder(channel: String, title: Int, text: String) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_pilot)
        .setColor(context.getColor(R.color.primary))
        .setContentTitle(context.getString(title))
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setPublicVersion(publicVersion(channel, title))
        .setContentIntent(
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE,
            ),
        )

    /** On a locked phone the question or answer itself stays hidden. */
    private fun publicVersion(channel: String, title: Int): Notification = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_pilot)
        .setContentTitle(context.getString(title))
        .build()

    private fun stopIntent(): PendingIntent =
        PendingIntent.getBroadcast(context, 0, Intent(context, StopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)

    private companion object {
        const val WORKING = "working"
        const val ATTENTION = "attention"
        const val ID = 1
    }
}

/** The Stop button in the notification. */
class StopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Pilot.stop(context.getString(R.string.stopped))
}
