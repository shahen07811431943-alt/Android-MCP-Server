package com.shahen.androidmcp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.net.NetworkInterface

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7301)
        }
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { Dashboard() } } }
    }
}

@Composable
private fun Dashboard() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(ServerService.PREFS, Context.MODE_PRIVATE) }
    val tokenStore = remember { TokenStore(context) }
    var token by remember { mutableStateOf(tokenStore.getOrCreate()) }
    val tunnelTokenStore = remember { TunnelTokenStore(context) }
    var tunnelToken by remember { mutableStateOf(tunnelTokenStore.get()) }
    var publicHost by remember { mutableStateOf(prefs.getString("public_hostname", "") ?: "") }
    var tunnelRunning by remember { mutableStateOf(prefs.getBoolean(CloudflareTunnelService.KEY_TUNNEL_RUNNING, false)) }
    var tunnelError by remember { mutableStateOf(prefs.getString(CloudflareTunnelService.KEY_TUNNEL_ERROR, "") ?: "") }
    var showToken by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(prefs.getBoolean(ServerService.KEY_RUNNING, false)) }
    var error by remember { mutableStateOf(prefs.getString(ServerService.KEY_ERROR, "") ?: "") }
    var portText by remember { mutableStateOf(prefs.getInt(ServerService.KEY_PORT, 8765).toString()) }
    var currentIp by remember { mutableStateOf(localIpv4()) }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        while (true) {
            running = prefs.getBoolean(ServerService.KEY_RUNNING, false)
            error = prefs.getString(ServerService.KEY_ERROR, "") ?: ""
            tunnelRunning = prefs.getBoolean(CloudflareTunnelService.KEY_TUNNEL_RUNNING, false)
            tunnelError = prefs.getString(CloudflareTunnelService.KEY_TUNNEL_ERROR, "") ?: ""
            delay(1000)
        }
    }

    fun copy(label: String, value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        message = "$label: تم النسخ"
    }

    fun startServer() {
        val port = portText.toIntOrNull()
        if (port == null || port !in 1024..65535) {
            message = "أدخل منفذاً صحيحاً بين 1024 و65535"
            return
        }
        prefs.edit().putInt(ServerService.KEY_PORT, port).apply()
        val intent = Intent(context, ServerService::class.java).setAction(ServerService.ACTION_START)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        message = "تم إرسال طلب تشغيل الخادم"
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Android MCP Server", style = MaterialTheme.typography.headlineMedium)
        Text("لوحة التحكم بالخادم والاتصال")
        Card(colors = CardDefaults.cardColors(containerColor = if (running) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (running) "● الخادم يعمل" else "● الخادم متوقف", style = MaterialTheme.typography.titleLarge)
                Text(if (running) "الخدمة تعمل على هذا الهاتف" else "ابدأ الخادم لتمكين اتصالات MCP")
                if (error.isNotBlank()) Text("آخر خطأ: $error", color = MaterialTheme.colorScheme.error)
            }
        }

        Text("اتصال HTTPS الثابت", style = MaterialTheme.typography.titleMedium)
        Text(if (tunnelRunning) "● نفق Cloudflare متصل" else "● نفق Cloudflare غير متصل",
            color = if (tunnelRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        OutlinedTextField(
            value = publicHost,
            onValueChange = { publicHost = it.trim().removePrefix("https://").trimEnd('/') },
            label = { Text("النطاق العام الذي أعددته في Cloudflare") },
            placeholder = { Text("mcp.example.com") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        val endpoint = if (publicHost.isBlank()) "" else "https://${publicHost}/mcp"
        if (endpoint.isNotBlank()) Text(endpoint, fontFamily = FontFamily.Monospace)
        OutlinedTextField(
            value = tunnelToken,
            onValueChange = { tunnelToken = it.trim() },
            label = { Text("رمز Cloudflare Tunnel") },
            placeholder = { Text("الصق رمز النفق من لوحة Cloudflare") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Text("يُحفظ رمز النفق مشفّراً داخل الهاتف. لا تشاركه مع أي شخص.", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = {
                if (publicHost.isBlank() || !publicHost.contains(".")) {
                    message = "أدخل اسم النطاق العام أولاً"
                } else {
                    val validTunnelToken = TunnelTokenStore.extractAndValidate(tunnelToken)
                    if (validTunnelToken == null) {
                        message = "رمز Cloudflare غير صالح؛ الصق رمز النفق أو أمر التثبيت كاملاً"
                    } else {
                        tunnelToken = validTunnelToken
                        tunnelTokenStore.save(validTunnelToken)
                        prefs.edit().putString("public_hostname", publicHost).apply()
                        if (!running) startServer()
                        val intent = Intent(context, CloudflareTunnelService::class.java).setAction(CloudflareTunnelService.ACTION_START)
                        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
                        message = "تم طلب تشغيل خادم MCP ونفق Cloudflare"
                    }
                }
            }, modifier = Modifier.weight(1f), enabled = !tunnelRunning) { Text("تشغيل الاتصال الخارجي") }
            Button(onClick = {
                context.startService(Intent(context, CloudflareTunnelService::class.java).setAction(CloudflareTunnelService.ACTION_STOP))
                message = "تم طلب إيقاف النفق"
            }, modifier = Modifier.weight(1f), enabled = tunnelRunning) { Text("إيقاف النفق") }
        }
        if (tunnelError.isNotBlank()) Text("خطأ النفق: $tunnelError", color = MaterialTheme.colorScheme.error)
        Button(onClick = {
            if (endpoint.isBlank()) message = "أدخل النطاق أولاً"
            else copy("MCP HTTPS URL", endpoint)
        }, modifier = Modifier.fillMaxWidth(), enabled = endpoint.isNotBlank()) { Text("نسخ عنوان HTTPS الثابت") }

        Text("رمز المصادقة (Bearer Token)", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = token, onValueChange = {}, readOnly = true, singleLine = true,
            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { showToken = !showToken }) { Text(if (showToken) "إخفاء الرمز" else "إظهار الرمز") }
            Button(onClick = { copy("Bearer Token", token) }) { Text("نسخ الرمز") }
            TextButton(onClick = {
                token = tokenStore.rotate()
                if (running) {
                    context.stopService(Intent(context, ServerService::class.java))
                    val intent = Intent(context, ServerService::class.java).setAction(ServerService.ACTION_START)
                    if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
                }
                message = "تم إنشاء رمز جديد"
            }) { Text("تغيير الرمز") }
        }
        Button(onClick = { copy("MCP connection", "URL: ${if (endpoint.isBlank()) "https://[YOUR-HOSTNAME]/mcp" else endpoint}\nAuthorization: Bearer $token") }, modifier = Modifier.fillMaxWidth()) {
            Text("نسخ بيانات الاتصال كاملة")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = { startServer() }, modifier = Modifier.weight(1f), enabled = !running) { Text("تشغيل الخادم") }
            Button(onClick = {
                context.startService(Intent(context, ServerService::class.java).setAction(ServerService.ACTION_STOP))
                message = "تم إرسال طلب الإيقاف"
            }, modifier = Modifier.weight(1f), enabled = running) { Text("إيقاف الخادم") }
        }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        Text("الأدوات المتاحة", style = MaterialTheme.typography.titleMedium)
        Text("• device_info — معلومات الهاتف وإصدار Android")
        Text("• list_app_files — قائمة ملفات التطبيق الخاصة فقط")
        Text("ملاحظة: يجب إعداد Public Hostname في Cloudflare ليوجه إلى http://localhost:8765. لا تفتح منفذ الهاتف مباشرة على الإنترنت.", style = MaterialTheme.typography.bodySmall)
    }
}

private fun localIpv4(): String {
    return try {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { !it.isLoopbackAddress && it is java.net.Inet4Address }
            ?.hostAddress ?: "لم يُكتشف"
    } catch (_: Exception) { "لم يُكتشف" }
}
