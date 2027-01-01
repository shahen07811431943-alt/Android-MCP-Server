package com.shahen.androidmcp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder

class ServerService : Service() {
    private var mcpServer: McpServer? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "MCP Server", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                DiagnosticsManager.record(this, "INFO", "MCP server stop requested")
                mcpServer?.stop()
                mcpServer = null
                setState(false, "")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                val notification = Notification.Builder(this, CHANNEL_ID)
                    .setContentTitle("Android MCP Server")
                    .setContentText("MCP server is running")
                    .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                    .setOngoing(true)
                    .build()
                startForeground(NOTIFICATION_ID, notification)
                try {
                    if (mcpServer == null) {
                        DiagnosticsManager.record(this, "INFO", "MCP server startup requested on port ${prefs.getInt(KEY_PORT, 8765)}")
                        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
                        val port = prefs.getInt(KEY_PORT, 8765)
                        val token = TokenStore(this).getOrCreate()
                        mcpServer = McpServer(this, token, port).also { it.start() }
                    }
                    setState(true, "")
                } catch (e: Exception) {
                    DiagnosticsManager.record(this, "ERROR", "MCP server startup failure: ${e.stackTraceToString()}")
                    mcpServer?.stop()
                    mcpServer = null
                    setState(false, e.message ?: "تعذر تشغيل الخادم")
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_STICKY
    }

    private fun setState(running: Boolean, error: String) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_RUNNING, running)
            .putString(KEY_ERROR, error)
            .apply()
    }

    override fun onDestroy() {
        mcpServer?.stop()
        mcpServer = null
        setState(false, "")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.shahen.androidmcp.START"
        const val ACTION_STOP = "com.shahen.androidmcp.STOP"
        const val PREFS = "mcp_server_state"
        const val KEY_RUNNING = "running"
        const val KEY_ERROR = "last_error"
        const val KEY_PORT = "port"
        private const val CHANNEL_ID = "mcp_server_channel"
        private const val NOTIFICATION_ID = 7301
    }
}
