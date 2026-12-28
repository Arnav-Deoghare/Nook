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
import android.media.RingtoneManager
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
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.hasMedia
import com.arnav.nook.data.db.isSharedPost
import com.arnav.nook.data.db.kind
import com.arnav.nook.ui.theme.accentArgb

object Notifications {
    private const val CHANNEL_RELAY = "relay"
    private const val CHANNEL_MESSAGES = "messages"
    private const val CHANNEL_UPDATES = "updates"
    const val RELAY_ID = 1
    private const val MESSAGE_ID = 2
    private const val REACTION_ID = 3
    private const val UPDATE_ID = 4
    private const val CALL_ID = 5
    private const val MISSED_CALL_ID = 6

    /** Calls ring as long as the notification shows. A new id is needed to change its sound or vibration. */
    private const val CHANNEL_CALLS = "calls_1"
    private const val CHANNEL_ON_CALL = "on_call"
    const val ACTION_ANSWER = "com.arnav.nook.action.ANSWER"
    /** The id of the call an intent is about. */
    const val EXTRA_CALL = "call"

    /** The chat's shortcut: long-press the app icon, the share sheet's people row, and conversation notifications. */
    private const val SHORTCUT_ID = "chat"
    private const val CATEGORY_CONVERSATION = "android.shortcut.conversation"
    /** Matches the share-target in res/xml/shortcuts.xml, so the chat shows in the share sheet's top row. */
    private const val CATEGORY_SHARE_TARGET = "com.arnav.nook.SHARE_TARGET"

    /**
     * What a notification is about. Each has its own channel, so it can be told apart by feel.
     * [vibration] is in milliseconds: wait, buzz, wait, buzz…
     */
    enum class Kind(val id: String, val title: String, val description: String, vararg val vibration: Long) {
        TEXT("text", "Messages", "New messages. Two short buzzes.", 0, 80, 100, 80),
        MEDIA("media", "Photos, videos and files", "One long buzz.", 0, 400),
        VOICE("voice", "Voice notes", "A long buzz, then a short one.", 0, 300, 120, 80),
        REEL("reel", "Reels and posts", "Three short buzzes.", 0, 80, 100, 80, 100, 80),
        REACTION("reaction", "Reactions", "One short buzz.", 0, 80);

        companion object {
            fun of(m: MessageEntity): Kind = when {
                m.isSharedPost -> REEL
                m.kind == MessageEntity.KIND_VOICE -> VOICE
                m.hasMedia -> MEDIA
                else -> TEXT
            }
        }
    }

    /**
     * Android fixes a channel's sound and vibration once it exists, so each new sound choice gets
     * fresh channels ("messages_text_0", then "messages_text_1"…) and the old ones are removed.
     * To change a pattern in [Kind], change that kind's id too.
     */
    private fun channelId(kind: Kind, settings: SettingsStore): String =
        "${CHANNEL_MESSAGES}_${kind.id}_${settings.toneVersion.value}"

    fun createChannels(context: Context, settings: SettingsStore) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RELAY, "Background connection", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Required by Android to keep receiving messages without Google push. You can hide it."
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_UPDATES, "App updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "An update you started: how far it is, and when it needs you."
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_CALLS, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Rings with the phone's ringtone."
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                vibrationPattern = longArrayOf(0, 700, 600, 700, 1000)
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ON_CALL, "Current call", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows while you're on a call, with a button to hang up."
                setShowBadge(false)
            }
        )
        val before = nm.notificationChannels.filter { it.id.startsWith(CHANNEL_MESSAGES) }
        // Up to Dec 2026 one channel ("messages" or "messages_3") covered everything.
        val single = before.firstOrNull { it.id.removePrefix(CHANNEL_MESSAGES).matches(Regex("(_\\d+)?")) }
        for (kind in Kind.entries) {
            // Someone who turned these notifications off or down keeps that when the channel is replaced.
            val replaced = before.firstOrNull { it.id.matches(Regex("${CHANNEL_MESSAGES}_${kind.id}_\\d+")) } ?: single
            val importance = replaced?.importance ?: NotificationManager.IMPORTANCE_HIGH
            nm.createNotificationChannel(
                NotificationChannel(channelId(kind, settings), kind.title, importance).apply {
                    description = kind.description
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                    vibrationPattern = kind.vibration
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
        }
        val current = Kind.entries.map { channelId(it, settings) }
        for (old in before) {
            // Marking the chat as Priority makes Android add its own "<channel> : chat"; leave that be.
            if (current.none { old.id == it || old.id.startsWith("$it : ") }) nm.deleteNotificationChannel(old.id)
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
     * [kind] is what the newest message is, which decides how the phone vibrates.
     * Reply and Mark as read work without opening Nook. It makes no sound while muted or in quiet hours.
     */
    fun message(context: Context, kind: Kind, peerName: String, lines: List<Pair<String, Long>>?, unread: Int, silent: Boolean = false) {
        val settings = context.appContainer.settings
        if (settings.hideUntil.value > System.currentTimeMillis()) return
        val channel = channelId(kind, settings)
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
        val channel = channelId(Kind.REACTION, settings)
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

    /** How far the download of a Nook update is. Silent. */
    fun updateProgress(context: Context, version: String, percent: Int) = post(
        context, UPDATE_ID,
        NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_nook)
            .setContentTitle("Downloading Nook $version")
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openApp(context))
            .build(),
    )

    /** An update needs you, or is done. Takes the progress notification's place. */
    fun update(context: Context, title: String, text: String, silent: Boolean = false) = post(
        context, UPDATE_ID,
        NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_nook)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setSilent(silent || context.appContainer.settings.isQuietNow())
            .setContentIntent(openApp(context))
            .build(),
    )

    fun cancelUpdate(context: Context) = NotificationManagerCompat.from(context).cancel(UPDATE_ID)

    // ---------------------------------------------------------------- calls

    /** Opens the call [id], and answers it with [ACTION_ANSWER]. */
    private fun openCall(context: Context, id: String, action: String, request: Int): PendingIntent =
        PendingIntent.getActivity(
            context, request,
            Intent(context, MainActivity::class.java)
                .setAction(action)
                .putExtra(EXTRA_CALL, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** The notification that goes with [call]: ringing, on a call, or none. */
    fun call(context: Context, call: CallState?, peerName: String) {
        if (call == null || call.phase == CallState.Phase.ENDED) {
            NotificationManagerCompat.from(context).cancel(CALL_ID)
            return
        }
        val settings = context.appContainer.settings
        val ringing = call.phase == CallState.Phase.INCOMING
        val hangUp = PendingIntent.getBroadcast(
            context, 11,
            Intent(context, NotificationActionReceiver::class.java)
                .setAction(NotificationActionReceiver.ACTION_HANG_UP)
                .putExtra(EXTRA_CALL, call.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = openCall(context, call.id, Intent.ACTION_VIEW, 12)
        val builder = NotificationCompat.Builder(context, if (ringing) CHANNEL_CALLS else CHANNEL_ON_CALL)
            .setSmallIcon(R.drawable.ic_stat_nook)
            .setContentTitle(peerName)
            .setContentText(if (ringing) (if (call.video) "Video call" else "Voice call") else "On a call")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setContentIntent(open)
            .setOngoing(true)
        if (!ringing) {
            post(context, CALL_ID, builder.setSilent(true).addAction(R.drawable.ic_stat_nook, "Hang up", hangUp).build())
            return
        }
        val quiet = settings.isQuietNow() || settings.hideUntil.value > System.currentTimeMillis()
        val n = builder
            .setStyle(
                NotificationCompat.CallStyle.forIncomingCall(
                    peerPerson(context, peerName), hangUp, openCall(context, call.id, ACTION_ANSWER, 13),
                ).setIsVideo(call.video)
            )
            // Turns the screen on and shows the call there; with the phone in use it stays a banner.
            .setFullScreenIntent(open, true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setTimeoutAfter(60_000L)
            .setSilent(quiet)
            .build()
        // Repeats the ringtone and vibration until it's answered.
        if (!quiet) n.flags = n.flags or Notification.FLAG_INSISTENT
        post(context, CALL_ID, n)
    }

    fun missedCall(context: Context, peerName: String, video: Boolean) = post(
        context, MISSED_CALL_ID,
        NotificationCompat.Builder(context, channelId(Kind.TEXT, context.appContainer.settings))
            .setSmallIcon(R.drawable.ic_stat_nook)
            .setContentTitle(peerName)
            .setContentText(if (video) "Missed video call" else "Missed voice call")
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build(),
    )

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
