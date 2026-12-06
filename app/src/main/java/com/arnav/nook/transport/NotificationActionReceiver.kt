package com.arnav.nook.transport

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.arnav.nook.appContainer
import kotlinx.coroutines.launch

/** Handles Reply and Mark as read on the message notification, without opening Nook. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val container = context.appContainer
        val pending = goAsync()
        container.appScope.launch {
            try {
                when (intent.action) {
                    ACTION_REPLY -> {
                        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()?.trim()
                        // Replying means you've read what you're replying to.
                        if (container.chat.markRead(container.settings.readReceipts.value)) container.kickOutbox()
                        if (!text.isNullOrEmpty() && container.chat.send(text)) container.kickOutbox()
                    }
                    ACTION_MARK_READ -> {
                        if (container.chat.markRead(container.settings.readReceipts.value)) container.kickOutbox()
                    }
                }
            } catch (_: Exception) {
            } finally {
                Notifications.cancelMessages(context)
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_REPLY = "com.arnav.nook.action.REPLY"
        const val ACTION_MARK_READ = "com.arnav.nook.action.MARK_READ"
        const val KEY_REPLY = "reply"
    }
}
