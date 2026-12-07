package com.instalogger.app.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.instalogger.app.InstaLoggerApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_MARK_READ) {
            val notificationId = intent.getLongExtra(EXTRA_NOTIFICATION_ID, -1L)
            val notificationTag = intent.getStringExtra(EXTRA_NOTIFICATION_TAG)
            val systemNotifId = intent.getIntExtra(EXTRA_SYSTEM_NOTIF_ID, -1)
            if (notificationId != -1L) {
                val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val resolvedIntId = if (systemNotifId > 0) systemNotifId else (notificationId and 0x7FFFFFFFL).toInt()
                if (!notificationTag.isNullOrBlank()) {
                    notificationManager.cancel(notificationTag, resolvedIntId)
                    notificationManager.cancel(notificationTag, (notificationId and 0x7FFFFFFFL).toInt())
                }
                if (resolvedIntId != InstaLoggerForegroundService.NOTIFICATION_ID) {
                    notificationManager.cancel(resolvedIntId)
                }
                val fallbackIntId = notificationId.toInt()
                if (fallbackIntId != InstaLoggerForegroundService.NOTIFICATION_ID) {
                    notificationManager.cancel(fallbackIntId)
                }

                val app = context.applicationContext as? InstaLoggerApp
                val repository = app?.notificationRepository
                if (repository != null) {
                    val pendingResult = goAsync()
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            repository.markAsRead(notificationId)
                        } catch (_: Exception) {
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_MARK_READ = "com.instalogger.app.ACTION_MARK_READ"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
        const val EXTRA_NOTIFICATION_TAG = "extra_notification_tag"
        const val EXTRA_SYSTEM_NOTIF_ID = "extra_system_notif_id"
    }
}
