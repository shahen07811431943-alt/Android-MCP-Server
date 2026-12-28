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
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_TUNNEL_RUNNING, false)
                    .putString(KEY_PUBLIC_URL, "")
                    .putString(KEY_TUNNEL_ERROR, "").apply()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START_QUICK, ACTION_START_NAMED -> {
                startForeground(NOTIFICATION_ID, notification("جارٍ إنشاء اتصال HTTPS…"))
                if (process != null) return START_STICKY
                stopping.set(false)
                val quick = intent.action == ACTION_START_QUICK
                Thread { runTunnel(quick) }.start()
            }
        }
        return START_STICKY
    }

    private fun runTunnel(quick: Boolean) {
        try {
            val nativeDir = applicationInfo.nativeLibraryDir
            val binary = File(nativeDir, "libcloudflared.so")
            require(binary.exists()) { "محرك النفق غير موجود داخل APK لهذا المعمارية" }

            val command = mutableListOf(binary.absolutePath, "tunnel", "--no-autoupdate",
                "--edge-ip-version", "4", "--protocol", "http2")
            if (quick) {
                command += listOf("--url", "http://127.0.0.1:8765")
            } else {
                val token = TunnelTokenStore(this).get()
                require(token.isNotBlank()) { "رمز النفق غير محفوظ" }
                command += listOf("run", "--token", token)
            }

            val child = ProcessBuilder(command).redirectErrorStream(true).start()
            process = child
            child.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    Log.i(TAG, line)
                    val quickUrl = QUICK_URL.find(line)?.value
                    if (quick && quickUrl != null) {
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putString(KEY_PUBLIC_URL, quickUrl)
                            .putBoolean(KEY_TUNNEL_RUNNING, true)
                            .putString(KEY_TUNNEL_ERROR, "").apply()
                        getSystemService(NotificationManager::class.java).notify(
                            NOTIFICATION_ID, notification("اتصال HTTPS جاهز")
                        )
                    }
                    if (line.contains("Registered tunnel connection", ignoreCase = true)) {
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putBoolean(KEY_TUNNEL_RUNNING, true).putString(KEY_TUNNEL_ERROR, "").apply()
                        getSystemService(NotificationManager::class.java).notify(
                            NOTIFICATION_ID, notification("نفق Cloudflare متصل")
                        )
                    } else if (line.contains("error", ignoreCase = true) || line.contains("failed", ignoreCase = true)) {
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putString(KEY_TUNNEL_ERROR, line.take(300)).apply()
                    }
                }
            }
            val exit = child.waitFor()
            if (!stopping.get()) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_TUNNEL_RUNNING, false)
                    .putString(KEY_PUBLIC_URL, "")
                    .putString(KEY_TUNNEL_ERROR, "انتهى محرك النفق برمز $exit").apply()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Tunnel failure", e)
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_TUNNEL_RUNNING, false)
                .putString(KEY_PUBLIC_URL, "")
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
        const val ACTION_START_QUICK = "com.shahen.androidmcp.TUNNEL_START_QUICK"
        const val ACTION_START_NAMED = "com.shahen.androidmcp.TUNNEL_START_NAMED"
        const val ACTION_STOP = "com.shahen.androidmcp.TUNNEL_STOP"
        const val PREFS = "mcp_server_state"
        const val KEY_TUNNEL_RUNNING = "tunnel_running"
        const val KEY_TUNNEL_ERROR = "tunnel_error"
        const val KEY_PUBLIC_URL = "public_url"
        private val QUICK_URL = Regex("https://[a-z0-9-]+\\.trycloudflare\\.com", RegexOption.IGNORE_CASE)
        private const val CHANNEL = "mcp_https_tunnel"
        private const val NOTIFICATION_ID = 7302
        private const val TAG = "McpCloudflareTunnel"
    }
}
