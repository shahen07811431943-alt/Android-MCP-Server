package com.shahen.androidmcp

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.Debug
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Collects on-device diagnostic facts without transmitting secrets or changing service state.
 * Reports are generated only after the user taps the diagnostics button.
 */
object DiagnosticsManager {
    private const val DIR = "diagnostics"
    private const val LOG = "diagnostics.log"
    private const val MAX_LOG_BYTES = 512 * 1024
    @Volatile private var installed = false

    @Synchronized
    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            append(app, "FATAL", "Uncaught exception on thread ${thread.name}: ${error.stackTraceToString()}")
            previous?.uncaughtException(thread, error)
        }
        append(app, "INFO", "Diagnostics initialized; appVersion=${versionName(app)}")
    }

    fun record(context: Context, level: String, message: String) {
        append(context.applicationContext, level, message)
    }

    fun createFullReport(context: Context): String {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(ServerService.PREFS, Context.MODE_PRIVATE)
        val pm = app.packageManager
        val appInfo = app.applicationInfo
        val nativeDir = File(appInfo.nativeLibraryDir)
        val nativeFiles = nativeDir.listFiles()?.sortedBy { it.name }.orEmpty()
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val network = connectivity.activeNetwork
        val caps = network?.let { connectivity.getNetworkCapabilities(it) }
        val links = network?.let { connectivity.getLinkProperties(it) }
        val lines = mutableListOf<String>()
        fun add(key: String, value: Any?) { lines += "$key: ${value ?: "غير متاح"}" }

        lines += "ANDROID MCP SERVER — FULL DIAGNOSTICS"
        add("Generated at", timestamp())
        add("App package", app.packageName)
        add("App version", versionName(app))
        add("Version code", runCatching { pm.getPackageInfo(app.packageName, 0).longVersionCode }.getOrNull())
        add("Android", "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        add("Device", "${Build.MANUFACTURER} ${Build.MODEL}")
        add("ABI", Build.SUPPORTED_ABIS.joinToString())
        add("App process", android.os.Process.myPid())
        add("Native library directory", nativeDir.absolutePath)
        add("Native directory exists", nativeDir.isDirectory)
        add("Native library files", nativeFiles.size)
        nativeFiles.forEach { file ->
            lines += "  - ${file.name}: ${file.length()} bytes; readable=${file.canRead()}; executable=${file.canExecute()}"
        }
        listOf("libcloudflared.so", "libtalloc.so", "libc.so", "libproot.so").forEach { name ->
            val file = File(nativeDir, name)
            lines += "Native check $name: exists=${file.exists()}, bytes=${if (file.exists()) file.length() else 0}, readable=${file.canRead()}"
        }
        add("MCP service stored state", prefs.getBoolean(ServerService.KEY_RUNNING, false))
        add("MCP last stored error", prefs.getString(ServerService.KEY_ERROR, null)?.take(1000)?.ifBlank { "none" })
        val configuredPort = prefs.getInt(ServerService.KEY_PORT, 8765)
        add("MCP configured port", configuredPort)
        val localTcp = runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", configuredPort), 500)
                true
            }
        }.getOrDefault(false)
        add("MCP loopback TCP probe", if (localTcp) "PASS" else "FAIL — no listener accepted TCP connection")
        add("Tunnel stored state", prefs.getBoolean(CloudflareTunnelService.KEY_TUNNEL_RUNNING, false))
        add("Tunnel last stored error", prefs.getString(CloudflareTunnelService.KEY_TUNNEL_ERROR, null)?.take(2000)?.ifBlank { "none" })
        add("Tunnel URL present", !prefs.getString(CloudflareTunnelService.KEY_PUBLIC_URL, "").isNullOrBlank())
        add("Network available", network != null)
        add("Network capabilities", buildList {
            if (caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true) add("INTERNET")
            if (caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) add("VALIDATED")
            if (caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true) add("WIFI")
            if (caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true) add("CELLULAR")
            if (caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) == true) add("ETHERNET")
        }.joinToString().ifBlank { "none/unknown" })
        add("DNS servers", links?.dnsServers?.joinToString() ?: "none")
        add("Memory available", "${Debug.getNativeHeapAllocatedSize()} bytes native heap allocated")
        add("App files directory writable", app.filesDir.canWrite())
        add("Diagnostics log bytes", logFile(app).length())
        lines += ""
        lines += "RECENT DIAGNOSTIC EVENTS (newest last)"
        val log = runCatching { logFile(app).takeIf { it.exists() }?.readText()?.takeLast(MAX_LOG_BYTES) }.getOrNull()
        lines += log?.lineSequence()?.toList()?.takeLast(1200) ?: listOf("No diagnostic events recorded.")
        lines += ""
        lines += "PRIVACY: Authorization tokens, tunnel tokens, and full public URLs are intentionally excluded."
        lines += "NOTE: Android does not expose historical system-wide crashes to ordinary apps. This report includes crashes captured by this app's uncaught-exception handler and errors explicitly recorded by app services."
        return lines.joinToString("\n")
    }

    private fun append(context: Context, level: String, message: String) {
        runCatching {
            val file = logFile(context)
            file.parentFile?.mkdirs()
            if (file.exists() && file.length() > MAX_LOG_BYTES) {
                val old = File(file.parentFile, "$LOG.1")
                old.delete()
                file.renameTo(old)
            }
            file.appendText("[${timestamp()}] [$level] ${message.take(12000)}\n")
        }
    }

    private fun logFile(context: Context) = File(File(context.filesDir, DIR), LOG)
    private fun timestamp() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(Date())
    private fun versionName(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
    }.getOrDefault("unknown")
}
