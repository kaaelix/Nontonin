package com.nontonin.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class TvChannelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == "android.media.tv.action.INITIALIZE_PROGRAMS" ||
            action == Intent.ACTION_BOOT_COMPLETED
        ) {
            val pending = goAsync()
            TvChannelsHelper.syncInBackground(context, force = true) {
                try {
                    pending.finish()
                } catch (_: Throwable) {
                }
            }
        }
    }
}
