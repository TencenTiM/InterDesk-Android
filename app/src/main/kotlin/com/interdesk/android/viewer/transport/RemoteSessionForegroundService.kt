package com.interdesk.android.viewer.transport

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.interdesk.android.viewer.MainActivity

/**
 * Foreground service keeping an active remote desktop session alive when briefly backgrounded,
 * preventing Android from immediately reclaiming TCP/UDP sockets during app switches.
 */
class RemoteSessionForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "ArcDeck 远控会话运行中" }
        val text = intent?.getStringExtra(EXTRA_TEXT).orEmpty().ifBlank { "保持远程连接与后台快速恢复" }
        val notification = buildNotification(title, text)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    private fun buildNotification(title: String, text: String): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
        val channel = NotificationChannel(
            CHANNEL_ID,
            "远控会话保活",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "arcdeck_remote_session"
        private const val LEGACY_CHANNEL_ID = "interdesk_remote_session"
        private const val NOTIFICATION_ID = 50002
        private const val ACTION_START = "com.arcdeck.android.viewer.START_SESSION_SERVICE"
        private const val ACTION_STOP = "com.arcdeck.android.viewer.STOP_SESSION_SERVICE"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_TEXT = "text"

        fun start(context: Context, deviceName: String) {
            runCatching {
                val intent = Intent(context.applicationContext, RemoteSessionForegroundService::class.java).apply {
                    action = ACTION_START
                    putExtra(EXTRA_TITLE, "正在远控 $deviceName")
                    putExtra(EXTRA_TEXT, "点击返回远程桌面")
                }
                context.applicationContext.startForegroundService(intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context.applicationContext, RemoteSessionForegroundService::class.java)
                context.applicationContext.stopService(intent)
            }
        }
    }
}
