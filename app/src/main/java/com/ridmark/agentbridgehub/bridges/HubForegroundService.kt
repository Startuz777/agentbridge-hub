package com.ridmark.agentbridgehub.bridges

import android.app.NotificationChannel
import android.app.NotificationImportance
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.ridmark.agentbridgehub.R
import timber.log.Timber

/**
 * ForegroundService for AgentBridge Hub.
 *
 * Runs the embedded Ktor HTTP server and keeps the hub active in the
 * background. A persistent notification is shown while the service is running.
 *
 * This is a Commit 1 placeholder — the actual Ktor server start logic is
 * added in Commit 2+ once the API contract and bridge endpoints are defined.
 */
class HubForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "agentbridge_hub_channel"
        const val NOTIFICATION_ID = 1
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Timber.i("HubForegroundService created")

        // Create the notification channel required on Android O+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AgentBridge Hub",
                NotificationImportance.DEFAULT
            ).apply {
                description = "Hub service notifications"
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("AgentBridge Hub")
            .setContentText("Hub service running — tap to open.")
            .setSmallIcon(R.drawable.ic_hub)
            .setChannelId(CHANNEL_ID)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForeground(NOTIFICATION_ID, notification)
        }

        // Placeholder: actual server start goes here in later commits.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        Timber.i("HubForegroundService destroyed")
    }
}