package com.arnav.nook.transport

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.media.AudioAttributes
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.arnav.nook.BubbleActivity
import com.arnav.nook.MainActivity
import com.arnav.nook.R
import com.arnav.nook.appContainer
import com.arnav.nook.data.SettingsStore
import com.arnav.nook.ui.theme.accentArgb

object Notifications {
    private const val CHANNEL_RELAY = "relay"
    private const val CHANNEL_MESSAGES = "messages"
    const val RELAY_ID = 1
    private const val MESSAGE_ID = 2
    private const val REACTION_ID = 3

    /** The chat's shortcut: long-press the app icon, the share sheet's people row, and conversation notifications. */
    private const val SHORTCUT_ID = "chat"
    private const val CATEGORY_CONVERSATION = "android.shortcut.conversation"
    /** Matches the share-target in res/xml/shortcuts.xml, so the chat shows in the share sheet's top row. */
    private const val CATEGORY_SHARE_TARGET = "com.arnav.nook.SHARE_TARGET"

    /**
     * Android fixes a channel's sound once it exists, so each new sound choice gets a fresh
     * channel ("messages", then "messages_1", "messages_2"…) and the old one is removed.
     */
    private fun messageChannelId(settings: SettingsStore): String {
        val v = settings.toneVersion.value
        return if (v == 0) CHANNEL_MESSAGES else "${CHANNEL_MESSAGES}_$v"
    }

    fun createChannels(context: Context, settings: SettingsStore) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RELAY, "Background connection", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Required by Android to keep receiving messages without Google push. You can hide it."
                setShowBadge(false)
            }
        )
        val id = messageChannelId(settings)
        nm.createNotificationChannel(
            NotificationChannel(id, "Messages", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "New messages"
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                when (val tone = settings.tone.value) {
                    "" -> Unit // the phone's default notification sound
                    SettingsStore.TONE_SILENT -> setSound(null, null)
                    else -> setSound(
                        Uri.parse(tone),
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                }
            }
        )
        for (old in nm.notificationChannels) {
            if (old.id.startsWith(CHANNEL_MESSAGES) && old.id != id) nm.deleteNotificationChannel(old.id)
        }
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
     * Their profile photo if they sent one, otherwise a round letter avatar in the accent colour:
     * for the shortcut (and so the share sheet), the notification and the chat bubble.
     */
    private fun avatar(context: Context, name: String): IconCompat {
        val settings = context.appContainer.settings
        val size = 216 // adaptive icons are 108 dp with the middle 72 dp always visible
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val photo = try {
            context.appContainer.photos.peerPhotoPath.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        } catch (_: Exception) {
            null
        }
        if (photo != null) {
            canvas.drawBitmap(photo, null, android.graphics.Rect(0, 0, size, size), Paint(Paint.FILTER_BITMAP_FLAG))
            photo.recycle()
            return IconCompat.createWithAdaptiveBitmap(bmp)
        }
        canvas.drawColor(accentArgb(settings.accent.value, dark = false))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = size * 0.32f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val letter = name.trim().take(1).uppercase().ifBlank { "N" }
        val y = size / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(letter, size / 2f, y, paint)
        return IconCompat.createWithAdaptiveBitmap(bmp)
    }

    private fun peerPerson(context: Context, name: String, icon: IconCompat = avatar(context, name)): Person =
        Person.Builder().setName(name).setKey("peer").setIcon(icon).setImportant(true).build()

    private fun shortcut(context: Context, peerName: String): ShortcutInfoCompat {
        val name = peerName.ifBlank { "Chat" }
        val icon = avatar(context, name)
        return ShortcutInfoCompat.Builder(context, SHORTCUT_ID)
            .setShortLabel(name)
            .setLongLabel("Chat with $name")
            .setIcon(icon)
            .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW))
            .setLongLived(true)
            .setPerson(peerPerson(context, name, icon))
            .setCategories(setOf(CATEGORY_CONVERSATION, CATEGORY_SHARE_TARGET))
            .build()
    }

    /**
     * Keeps the chat shortcut up to date. Android uses it to show messages as a proper conversation
     * (top of the shade, priority and bubble options) and lists it when you long-press the app icon.
     */
    fun publishShortcut(context: Context, peerName: String) {
        try {
            ShortcutManagerCompat.pushDynamicShortcut(context, shortcut(context, peerName))
        } catch (_: Exception) {
        }
    }

    /** Asks the launcher to put a shortcut to the chat on the home screen. False if it can't. */
    fun pinShortcut(context: Context, peerName: String): Boolean =
        try {
            ShortcutManagerCompat.isRequestPinShortcutSupported(context) &&
                ShortcutManagerCompat.requestPinShortcut(context, shortcut(context, peerName), null)
        } catch (_: Exception) {
            false
        }

    fun removeShortcuts(context: Context) {
        try {
            ShortcutManagerCompat.removeAllDynamicShortcuts(context)
        } catch (_: Exception) {
        }
    }

    /**
     * The new-message notification, shown as a conversation with the other person (so it can be
     * prioritised or opened as a chat bubble). [lines] are the unread messages (oldest first) when
     * previews are on, or null when they're off, in which case it only says "New message".
     * Reply and Mark as read work without opening Nook. It makes no sound while muted or in quiet hours.
     */
    fun message(context: Context, peerName: String, lines: List<Pair<String, Long>>?, unread: Int, silent: Boolean = false) {
        val settings = context.appContainer.settings
        if (settings.hideUntil.value > System.currentTimeMillis()) return
        val channel = messageChannelId(settings)
        publishShortcut(context, peerName)
        val icon = avatar(context, peerName)
        val them = peerPerson(context, peerName, icon)
        val me = Person.Builder().setName("You").build()

        val style = NotificationCompat.MessagingStyle(me)
        if (lines != null && lines.isNotEmpty()) {
            for ((text, time) in lines.takeLast(6)) style.addMessage(text, time, them)
        } else {
            val text = if (unread > 1) "$unread new messages" else "New message"
            style.addMessage(text, System.currentTimeMillis(), them)
        }

        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_nook)
            .setStyle(style)
            .setShortcutId(SHORTCUT_ID)
            .setNumber(unread)
            .setBadgeIconType(NotificationCompat.BADGE_ICON_SMALL)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setSilent(silent || settings.isQuietNow())
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, channel)
                    .setSmallIcon(R.drawable.ic_stat_nook)
                    .setContentTitle("Nook")
                    .setContentText("New message")
                    .build()
            )
            .setContentIntent(openApp(context))

        // Open the chat as a floating bubble, if the person has allowed bubbles for this conversation.
        val bubbleIntent = PendingIntent.getActivity(
            context,
            3,
            Intent(context, BubbleActivity::class.java).setAction(Intent.ACTION_VIEW),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        builder.setBubbleMetadata(
            NotificationCompat.BubbleMetadata.Builder(bubbleIntent, icon)
                .setDesiredHeight(640)
                .build()
        )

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

    /** They reacted to one of your messages. Follows the same muting as messages; a newer one replaces it. */
    fun reaction(context: Context, peerName: String, text: String) {
        val settings = context.appContainer.settings
        if (settings.hideUntil.value > System.currentTimeMillis()) return
        val channel = messageChannelId(settings)
        post(
            context, REACTION_ID,
            NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_stat_nook)
                .setContentTitle(peerName)
                .setContentText(text)
                .setAutoCancel(true)
                .setSilent(settings.isQuietNow())
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(
                    NotificationCompat.Builder(context, channel)
                        .setSmallIcon(R.drawable.ic_stat_nook)
                        .setContentTitle("Nook")
                        .setContentText("New reaction")
                        .build()
                )
                .setContentIntent(openApp(context))
                .build(),
        )
    }

    fun cancelMessages(context: Context) {
        val nm = NotificationManagerCompat.from(context)
        nm.cancel(MESSAGE_ID)
        nm.cancel(REACTION_ID)
    }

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
