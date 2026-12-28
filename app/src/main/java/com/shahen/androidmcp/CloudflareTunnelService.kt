package com.shahen.androidmcp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.Socket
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
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(KEY_TUNNEL_ERROR, "")
                    .putString(KEY_TUNNEL_LOG, "بدء تشغيل محرك Cloudflare…").apply()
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

            waitForMcpServer()
            val dnsServers = activeDnsServers()
            require(dnsServers.isNotEmpty()) { "لم يتمكن Android من توفير خوادم DNS للشبكة الحالية" }

            val command = mutableListOf(binary.absolutePath, "tunnel", "--no-autoupdate",
                "--edge-ip-version", "4", "--protocol", "http2")
            if (quick) {
                command += listOf("--url", "http://127.0.0.1:8765")
            } else {
                val token = TunnelTokenStore(this).get()
                require(token.isNotBlank()) { "رمز النفق غير محفوظ" }
                command += listOf("run", "--token", token)
            }

            // cloudflared is a Go/Linux executable. Go may not discover Android's
            // system CA store automatically. Export Android system roots as PEM.
            // TLS verification remains enabled; never use an insecure-skip-verify flag.
            val caBundle = createAndroidCaBundle()
            val builder = ProcessBuilder(command).redirectErrorStream(true)
            builder.environment()["SSL_CERT_FILE"] = caBundle.absolutePath
            builder.environment()["SSL_CERT_DIR"] = ""
            val child = builder.start()
            process = child
            appendTunnelLog("تم تجهيز حزمة شهادات Android الموثوقة؛ حجمها: " + caBundle.length() + " بايت")
            // The bundled cloudflared binary has /etc/resolv.conf redirected to stdin.
            // Feed Android's active network DNS configuration before reading its logs.
            child.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                dnsServers.forEach { dns -> writer.write("nameserver $dns\n") }
            }
            child.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    Log.i(TAG, line)
                    val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
                    val previous = prefs.getString(KEY_TUNNEL_LOG, "") ?: ""
                    prefs.edit().putString(KEY_TUNNEL_LOG, (previous + "\n" + line).takeLast(6000)).apply()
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
            val detail = e.javaClass.simpleName + ": " + (e.message ?: "تعذر تشغيل النفق")
            appendTunnelLog("استثناء أثناء تشغيل النفق: " + detail)
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_TUNNEL_RUNNING, false)
                .putString(KEY_PUBLIC_URL, "")
                .putString(KEY_TUNNEL_ERROR, detail.take(300)).apply()
        } finally {
            process = null
            if (!stopping.get()) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun waitForMcpServer() {
        val deadline = System.currentTimeMillis() + 15_000
        var lastError: Exception? = null
        while (System.currentTimeMillis() < deadline && !stopping.get()) {
            try {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", 8765), 500) }
                return
            } catch (e: Exception) {
                lastError = e
                Thread.sleep(250)
            }
        }
        if (stopping.get()) throw IllegalStateException("تم إيقاف إنشاء الاتصال")
        throw IllegalStateException("خادم MCP لم يصبح جاهزاً خلال 15 ثانية", lastError)
    }

    private fun createAndroidCaBundle(): File {
        val candidates = listOf(
            File("/apex/com.android.conscrypt/cacerts"),
            File("/system/etc/security/cacerts")
        )
        val certFiles = candidates
            .firstOrNull { it.isDirectory && !it.listFiles().isNullOrEmpty() }
            ?.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".0") }
            .orEmpty()
            .sortedBy { it.name }

        if (certFiles.isEmpty()) {
            throw IllegalStateException(
                "لم يتم العثور على شهادات الجذر الموثوقة في مخزن Android (/apex أو /system)"
            )
        }

        val bundle = File(cacheDir, "android-system-ca-bundle.pem")
        FileOutputStream(bundle, false).use { output ->
            var written = 0
            certFiles.forEach { cert ->
                val bytes = cert.readBytes()
                val text = String(bytes, Charsets.US_ASCII)
                if (text.contains("-----BEGIN CERTIFICATE-----")) {
                    output.write(bytes)
                    output.write('\n'.code)
                    written++
                }
            }
            if (written == 0) {
                throw IllegalStateException("ملفات شهادات Android لا تحتوي شهادات PEM صالحة")
            }
            appendTunnelLog("عدد شهادات الجذر الموثوقة المتاحة: " + written)
        }
        return bundle
    }

    private fun appendTunnelLog(message: String) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val previous = prefs.getString(KEY_TUNNEL_LOG, "") ?: ""
        prefs.edit().putString(KEY_TUNNEL_LOG, (previous + "\\n" + message).takeLast(6000)).apply()
    }

    private fun activeDnsServers(): List<String> {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val network = connectivity.activeNetwork ?: return emptyList()
        return connectivity.getLinkProperties(network)?.dnsServers
            ?.mapNotNull { it.hostAddress?.substringBefore("%") }
            ?.filter { it.isNotBlank() }
            .orEmpty()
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
        const val KEY_TUNNEL_LOG = "tunnel_log"
        const val KEY_PUBLIC_URL = "public_url"
        private val QUICK_URL = Regex("https://[a-z0-9-]+\\.trycloudflare\\.com", RegexOption.IGNORE_CASE)
        private const val CHANNEL = "mcp_https_tunnel"
        private const val NOTIFICATION_ID = 7302
        private const val TAG = "McpCloudflareTunnel"
    }
}
