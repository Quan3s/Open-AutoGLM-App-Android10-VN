package com.autoglm.app.service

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
import androidx.core.app.ServiceCompat
import com.autoglm.app.MainActivity
import com.autoglm.app.R

/**
 * Android 10+ requires a foreground service of type "mediaProjection"
 * whenever MediaProjection is active. This service only keeps that
 * notification alive; the capture itself lives in ScreenCaptureManager.
 */
class ScreenCaptureService : Service() {

    companion object {
        private const val CHANNEL_ID = "autoglm_screen_capture"
        private const val NOTIFICATION_ID = 1002
    }

    override fun onCreate() {
        super.onCreate()

        // Channel must exist before startForeground() on Android 8+.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel =
                    NotificationChannel(
                            CHANNEL_ID,
                            "AutoGLM ghi màn hình",
                            NotificationManager.IMPORTANCE_LOW
                    )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
        ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                createNotification(),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                } else {
                    0
                }
        )
    }

    private fun createNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent =
                PendingIntent.getActivity(
                        this,
                        0,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
        return NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("AutoGLM đang ghi màn hình")
                .setContentText("Dùng để đọc giao diện hiện tại và thực hiện tác vụ tự động")
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null
}
