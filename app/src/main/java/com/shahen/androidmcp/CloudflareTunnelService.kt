package com.shahen.androidmcp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class CloudflareTunnelService : Service() {
    @Volatile private var process: Process? = null
    private val stopping = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "MCP HTTPS Tunnel", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopping.set(true)
                process?.destroy()
                process?.destroyForcibly()
                process = null
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_TUNNEL_RUNNING, false).putString(KEY_TUNNEL_ERROR, "").apply()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                startForeground(NOTIFICATION_ID, notification("Connecting to Cloudflare…"))
                if (process != null) return START_STICKY
                stopping.set(false)
                Thread { runTunnel() }.start()
            }
        }
        return START_STICKY
    }

    private fun runTunnel() {
        try {
            val token = TunnelTokenStore(this).get()
            require(token.isNotBlank()) { "أدخل رمز Cloudflare Tunnel أولاً" }
            val nativeDir = applicationInfo.nativeLibraryDir
            val binary = File(nativeDir, "libcloudflared.so")
            require(binary.exists()) { "محرك Cloudflare غير موجود داخل APK لهذا المعمارية" }

            val resolver = File(filesDir, "mcp-resolv.conf")
            resolver.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")

            val builder = ProcessBuilder(
                binary.absolutePath, "tunnel", "--no-autoupdate",
                "--edge-ip-version", "4", "--protocol", "http2",
                "run", "--token", token
            )
            builder.environment()["GODEBUG"] = "netdns=go"
            builder.redirectInput(resolver)
            builder.redirectErrorStream(true)
            val child = builder.start()
            process = child
            child.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    Log.i(TAG, line)
                    if (line.contains("Registered tunnel connection", ignoreCase = true)) {
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putBoolean(KEY_TUNNEL_RUNNING, true).putString(KEY_TUNNEL_ERROR, "").apply()
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification("Cloudflare tunnel connected"))
                    } else if (line.contains("error", ignoreCase = true) || line.contains("failed", ignoreCase = true)) {
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_TUNNEL_ERROR, line.take(300)).apply()
                    }
                }
            }
            val exit = child.waitFor()
            if (!stopping.get()) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_TUNNEL_RUNNING, false)
                    .putString(KEY_TUNNEL_ERROR, "انتهى محرك النفق برمز $exit").apply()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Tunnel failure", e)
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_TUNNEL_RUNNING, false)
                .putString(KEY_TUNNEL_ERROR, e.message ?: "تعذر تشغيل النفق").apply()
        } finally {
            process = null
            if (!stopping.get()) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun notification(text: String): Notification =
        Notification.Builder(this, CHANNEL).setContentTitle("Android MCP Server")
            .setContentText(text).setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setOngoing(true).build()

    override fun onDestroy() {
        stopping.set(true)
        process?.destroy()
        process?.destroyForcibly()
        process = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.shahen.androidmcp.TUNNEL_START"
        const val ACTION_STOP = "com.shahen.androidmcp.TUNNEL_STOP"
        const val PREFS = "mcp_server_state"
        const val KEY_TUNNEL_RUNNING = "tunnel_running"
        const val KEY_TUNNEL_ERROR = "tunnel_error"
        private const val CHANNEL = "mcp_https_tunnel"
        private const val NOTIFICATION_ID = 7302
        private const val TAG = "McpCloudflareTunnel"
    }
}
