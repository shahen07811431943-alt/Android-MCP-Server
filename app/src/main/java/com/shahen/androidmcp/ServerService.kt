package com.shahen.androidmcp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.Build

class ServerService : Service() {
    private var mcpServer: McpServer? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "MCP Server", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                mcpServer?.stop()
                mcpServer = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val notification = if (Build.VERSION.SDK_INT >= 26) {
                    Notification.Builder(this, CHANNEL_ID)
                } else {
                    @Suppress("DEPRECATION")
                    Notification.Builder(this)
                }.setContentTitle("Android MCP Server")
                    .setContentText("Server active on port 8765")
                    .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                    .setOngoing(true)
                    .build()
                startForeground(NOTIFICATION_ID, notification)
                if (mcpServer == null) {
                    val token = TokenStore(this).getOrCreate()
                    mcpServer = McpServer(this, token).also { it.start() }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        mcpServer?.stop()
        mcpServer = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.shahen.androidmcp.START"
        const val ACTION_STOP = "com.shahen.androidmcp.STOP"
        private const val CHANNEL_ID = "mcp_server_channel"
        private const val NOTIFICATION_ID = 7301
    }
}
