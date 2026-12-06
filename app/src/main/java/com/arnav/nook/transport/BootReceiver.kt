package com.arnav.nook.transport

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.arnav.nook.appContainer
import kotlinx.coroutines.launch

/** Restarts the background connection after a reboot or an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val container = context.appContainer
        container.appScope.launch {
            try {
                if (container.chat.currentPeer() != null) RelayService.start(context.applicationContext)
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }
}
