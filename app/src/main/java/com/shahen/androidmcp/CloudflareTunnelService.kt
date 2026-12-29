package com.shahen.androidmcp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

class CloudflareTunnelService : Service() {
    @Volatile private var process: Process? = null
    private val stopping = AtomicBoolean(false)
    private val workerRunning = AtomicBoolean(false)
    private var cpuWakeLock: PowerManager.WakeLock? = null

    private fun acquireCpuWakeLock() {
        if (cpuWakeLock?.isHeld == true) return
        val powerManager = getSystemService(PowerManager::class.java)
        cpuWakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:McpTunnel").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseCpuWakeLock() {
        cpuWakeLock?.let { if (it.isHeld) it.release() }
        cpuWakeLock = null
    }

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
                releaseCpuWakeLock()
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_TUNNEL_ACTIVE, false)
                    .putBoolean(KEY_TUNNEL_RUNNING, false).apply()
                process?.destroy()
                process?.destroyForcibly()
                process = null
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_TUNNEL_RUNNING, false)
                    .putString(KEY_TUNNEL_ERROR, "").apply()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_START_QUICK, ACTION_START_NAMED -> {
                acquireCpuWakeLock()
                startForeground(NOTIFICATION_ID, notification("جارٍ إنشاء اتصال HTTPS…"))
                if (!workerRunning.compareAndSet(false, true)) return START_STICKY
                stopping.set(false)
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_TUNNEL_ACTIVE, true)
                    .putString(KEY_TUNNEL_ERROR, "")
                    .putString(KEY_TUNNEL_LOG, "بدء تشغيل محرك Cloudflare…").apply()
                val quick = intent.action == ACTION_START_QUICK
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(KEY_TUNNEL_MODE, if (quick) MODE_QUICK else MODE_NAMED).apply()
                Thread { runTunnel(quick) }.start()
            }
            null -> {
                acquireCpuWakeLock()
                val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
                val savedMode = prefs.getString(KEY_TUNNEL_MODE, MODE_QUICK) ?: MODE_QUICK
                if (!workerRunning.compareAndSet(false, true)) return START_STICKY
                stopping.set(false)
                prefs.edit().putBoolean(KEY_TUNNEL_ACTIVE, true).apply()
                startForeground(NOTIFICATION_ID, notification("استعادة اتصال Cloudflare…"))
                Thread { runTunnel(savedMode != MODE_NAMED) }.start()
            }
        }
        return START_STICKY
    }

    private fun runTunnel(quick: Boolean) {
        var retrySeconds = 2L
        try {
            val nativeDir = applicationInfo.nativeLibraryDir
            val binary = File(nativeDir, "libcloudflared.so")

            while (!stopping.get()) {
                try {
                    require(binary.exists()) { "محرك النفق غير موجود داخل APK لهذا المعمارية" }
                    val caBundle = createAndroidCaBundle()
                    waitForMcpServer()
                    val dnsServers = activeDnsServers()
                    require(dnsServers.isNotEmpty()) { "لا توجد خوادم DNS للشبكة الحالية" }

                    val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
                    val command = mutableListOf(binary.absolutePath, "tunnel", "--no-autoupdate",
                        "--edge-ip-version", "4", "--protocol", "http2")
                    if (quick) {
                        command += listOf("--url", "http://127.0.0.1:8765")
                    } else {
                        val tunnelToken = TunnelTokenStore(this).get()
                        require(tunnelToken.isNotBlank()) { "أدخل رمز Cloudflare Named Tunnel واحفظه أولاً" }
                        val hostname = prefs.getString(KEY_FIXED_HOSTNAME, "").orEmpty()
                            .trim().removePrefix("https://").removeSuffix("/")
                        require(hostname.contains(".") && !hostname.contains("/")) {
                            "أدخل اسم النطاق الكامل الذي ربطته في Cloudflare، مثل mcp.example.com"
                        }
                        prefs.edit().putString(KEY_PUBLIC_URL, "https://$hostname").apply()
                        command += listOf("run", "--token", tunnelToken)
                    }

                    val builder = ProcessBuilder(command).redirectErrorStream(true)
                    builder.environment()["SSL_CERT_FILE"] = caBundle.absolutePath
                    builder.environment()["SSL_CERT_DIR"] = ""
                    val child = builder.start()
                    process = child
                    child.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                        dnsServers.forEach { dns -> writer.write("nameserver $dns\n") }
                    }
                    child.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (stopping.get()) return@forEach
                            Log.i(TAG, line)
                            appendTunnelLog(line)
                            val quickUrl = QUICK_URL.find(line)?.value
                            if (quick && quickUrl != null) {
                                prefs.edit().putString(KEY_PUBLIC_URL, quickUrl).apply()
                            }
                            if (line.contains("Registered tunnel connection", ignoreCase = true)) {
                                prefs.edit().putBoolean(KEY_TUNNEL_RUNNING, true)
                                    .putString(KEY_TUNNEL_ERROR, "").apply()
                                getSystemService(NotificationManager::class.java).notify(
                                    NOTIFICATION_ID, notification("نفق Cloudflare متصل فعلياً")
                                )
                                retrySeconds = 2L
                            } else if (line.contains("error", ignoreCase = true) ||
                                line.contains("failed", ignoreCase = true)) {
                                prefs.edit().putBoolean(KEY_TUNNEL_RUNNING, false)
                                    .putString(KEY_TUNNEL_ERROR, line.take(300)).apply()
                            }
                        }
                    }
                    val exit = child.waitFor()
                    process = null
                    if (!stopping.get()) {
                        prefs.edit().putBoolean(KEY_TUNNEL_RUNNING, false)
                            .putString(KEY_TUNNEL_ERROR, "انقطع النفق (رمز الخروج $exit)؛ ستتم إعادة المحاولة تلقائياً").apply()
                        appendTunnelLog("انتهت جلسة النفق؛ إعادة المحاولة بعد $retrySeconds ثانية")
                    }
                } catch (e: Exception) {
                    val detail = e.javaClass.simpleName + ": " + (e.message ?: "تعذر تشغيل النفق")
                    appendTunnelLog("تعذر الاتصال: $detail")
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putBoolean(KEY_TUNNEL_RUNNING, false)
                        .putString(KEY_TUNNEL_ERROR, detail.take(300)).apply()
                } finally {
                    process?.destroy()
                    process = null
                }

                if (!stopping.get()) {
                    getSystemService(NotificationManager::class.java).notify(
                        NOTIFICATION_ID, notification("الاتصال غير متاح؛ إعادة المحاولة تلقائياً")
                    )
                    Thread.sleep(retrySeconds * 1000)
                    retrySeconds = (retrySeconds * 2).coerceAtMost(30L)
                }
            }
        } catch (e: Exception) {
            val detail = e.javaClass.simpleName + ": " + (e.message ?: "تعذر تشغيل النفق")
            appendTunnelLog("توقف مشغل النفق: $detail")
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_TUNNEL_RUNNING, false)
                .putString(KEY_TUNNEL_ERROR, detail.take(300)).apply()
        } finally {
            process?.destroy()
            process = null
            workerRunning.set(false)
            releaseCpuWakeLock()
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_TUNNEL_ACTIVE, false).apply()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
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
        releaseCpuWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START_QUICK = "com.shahen.androidmcp.TUNNEL_START_QUICK"
        const val ACTION_START_NAMED = "com.shahen.androidmcp.TUNNEL_START_NAMED"
        const val ACTION_STOP = "com.shahen.androidmcp.TUNNEL_STOP"
        const val PREFS = "mcp_server_state"
        const val KEY_TUNNEL_RUNNING = "tunnel_running"
        const val KEY_TUNNEL_ACTIVE = "tunnel_active"
        const val KEY_TUNNEL_ERROR = "tunnel_error"
        const val KEY_TUNNEL_LOG = "tunnel_log"
        const val KEY_PUBLIC_URL = "public_url"
        const val KEY_TUNNEL_MODE = "tunnel_mode"
        const val KEY_FIXED_HOSTNAME = "fixed_hostname"
        const val MODE_QUICK = "quick"
        const val MODE_NAMED = "named"
        private val QUICK_URL = Regex("https://[a-z0-9-]+\\.trycloudflare\\.com", RegexOption.IGNORE_CASE)
        private const val CHANNEL = "mcp_https_tunnel"
        private const val NOTIFICATION_ID = 7302
        private const val TAG = "McpCloudflareTunnel"
    }
}
