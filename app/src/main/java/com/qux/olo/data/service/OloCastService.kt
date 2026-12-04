package com.qux.olo.data.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.qux.olo.R
import com.qux.olo.data.network.OloCastBus

/**
 * Foreground service that keeps the UDP lyric/notification cast alive while the
 * phone screen is off. The actual 1,025-byte datagram loop lives in OloCastBus.
 */
class OloCastService : Service() {
    companion object {
        const val ACTION_START = "com.qux.olo.action.START_CAST"
        const val ACTION_STOP = "com.qux.olo.action.STOP_CAST"
        const val EXTRA_IP = "extra_ip"
        const val EXTRA_DEMO = "extra_demo"
        private const val CHANNEL_ID = "olo_cast"
        private const val NOTIFICATION_ID = 4210
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            OloCastBus.stop()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val demo = intent?.getBooleanExtra(EXTRA_DEMO, false) ?: false
        val ip = intent?.getStringExtra(EXTRA_IP)
            ?: getSharedPreferences("olo", MODE_PRIVATE).getString("device_ip", "192.168.4.1")
            ?: "192.168.4.1"
        startForegroundNotification(demo)
        if (!demo) {
            OloCastBus.start()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        OloCastBus.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundNotification(demo: Boolean) {
        val stopIntent = Intent(this, OloCastService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this,
            4211,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_olo)
            .setContentTitle(getString(R.string.cast_notification_title))
            .setContentText(
                if (demo) getString(R.string.cast_notification_demo)
                else getString(R.string.cast_notification_text)
            )
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.cast_stop), stopPending)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.cast_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.cast_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }
}
