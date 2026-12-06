package com.arnav.nook.transport

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.app.NotificationManagerCompat
import com.arnav.nook.MainActivity
import com.arnav.nook.R

object Notifications {
    private const val CHANNEL_RELAY = "relay"
    private const val CHANNEL_MESSAGES = "messages"
    const val RELAY_ID = 1
    private const val MESSAGE_ID = 2

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RELAY, "Background connection", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Required by Android to keep receiving messages without Google push. You can hide it."
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "New messages"
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
        )
    }

    private fun openApp(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun relay(context: Context, text: String): Notification =
        NotificationCompat.Builder(context, CHANNEL_RELAY)
            .setSmallIcon(R.drawable.ic_stat_nook)
            .setContentTitle("Nook")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openApp(context))
            .build()

    fun updateRelay(context: Context, text: String) = post(context, RELAY_ID, relay(context, text))

    /**
     * The new-message notification. [lines] are the unread messages (oldest first) when previews are
     * on, or null when they're off (then it only says "New message"). Reply and Mark as read work
     * from the notification without opening Nook. The unread count also feeds the launcher badge.
     */
    fun message(context: Context, peerName: String, lines: List<Pair<String, Long>>?, unread: Int) {
        val builder = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_nook)
            .setNumber(unread)
            .setBadgeIconType(NotificationCompat.BADGE_ICON_SMALL)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL_MESSAGES)
                    .setSmallIcon(R.drawable.ic_stat_nook)
                    .setContentTitle("Nook")
                    .setContentText("New message")
                    .build()
            )
            .setContentIntent(openApp(context))

        if (lines != null && lines.isNotEmpty()) {
            val me = Person.Builder().setName("You").build()
            val them = Person.Builder().setName(peerName).build()
            val style = NotificationCompat.MessagingStyle(me)
            for ((text, time) in lines.takeLast(6)) style.addMessage(text, time, them)
            builder.setStyle(style)
                .setContentTitle(peerName)
                .setContentText(lines.last().first)
        } else {
            val text = if (unread > 1) "$unread new messages" else "New message"
            builder.setContentTitle("Nook").setContentText(text)
        }

        val reply = RemoteInput.Builder(NotificationActionReceiver.KEY_REPLY).setLabel("Reply").build()
        val replyIntent = PendingIntent.getBroadcast(
            context,
            1,
            Intent(context, NotificationActionReceiver::class.java).setAction(NotificationActionReceiver.ACTION_REPLY),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val readIntent = PendingIntent.getBroadcast(
            context,
            2,
            Intent(context, NotificationActionReceiver::class.java).setAction(NotificationActionReceiver.ACTION_MARK_READ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        builder.addAction(
            NotificationCompat.Action.Builder(R.drawable.ic_stat_nook, "Reply", replyIntent)
                .addRemoteInput(reply)
                .setAllowGeneratedReplies(false)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .setShowsUserInterface(false)
                .build()
        )
        builder.addAction(
            NotificationCompat.Action.Builder(R.drawable.ic_stat_nook, "Mark as read", readIntent)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
                .setShowsUserInterface(false)
                .build()
        )
        post(context, MESSAGE_ID, builder.build())
    }

    fun cancelMessages(context: Context) = NotificationManagerCompat.from(context).cancel(MESSAGE_ID)

    fun cancelAll(context: Context) = NotificationManagerCompat.from(context).cancelAll()

    @SuppressLint("MissingPermission")
    private fun post(context: Context, id: Int, n: Notification) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        try {
            nm.notify(id, n)
        } catch (e: SecurityException) {
            // Notification permission not granted; nothing to do.
        }
    }
}
