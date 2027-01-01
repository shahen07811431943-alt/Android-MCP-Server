package com.shahen.androidmcp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiagnosticsManager.install(applicationContext)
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
    var publicUrl by remember { mutableStateOf(prefs.getString(CloudflareTunnelService.KEY_PUBLIC_URL, "") ?: "") }
    var tunnelRunning by remember { mutableStateOf(prefs.getBoolean(CloudflareTunnelService.KEY_TUNNEL_RUNNING, false)) }
    var tunnelError by remember { mutableStateOf(prefs.getString(CloudflareTunnelService.KEY_TUNNEL_ERROR, "") ?: "") }
    var showToken by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(prefs.getBoolean(ServerService.KEY_RUNNING, false)) }
    var error by remember { mutableStateOf(prefs.getString(ServerService.KEY_ERROR, "") ?: "") }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        while (true) {
            running = prefs.getBoolean(ServerService.KEY_RUNNING, false)
            error = prefs.getString(ServerService.KEY_ERROR, "") ?: ""
            tunnelRunning = prefs.getBoolean(CloudflareTunnelService.KEY_TUNNEL_RUNNING, false)
            tunnelError = prefs.getString(CloudflareTunnelService.KEY_TUNNEL_ERROR, "") ?: ""
            publicUrl = prefs.getString(CloudflareTunnelService.KEY_PUBLIC_URL, "") ?: ""
            delay(1000)
        }
    }

    fun copy(label: String, value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        message = "$label: تم النسخ"
    }

    fun startServer() {
        prefs.edit().putInt(ServerService.KEY_PORT, 8765).apply()
        val intent = Intent(context, ServerService::class.java).setAction(ServerService.ACTION_START)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
    }

    fun startAutomaticConnection() {
        startServer()
        val intent = Intent(context, CloudflareTunnelService::class.java)
            .setAction(CloudflareTunnelService.ACTION_START_QUICK)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        message = "جارٍ تشغيل الخادم وإنشاء عنوان HTTPS تلقائياً"
    }

    val endpoint = if (publicUrl.isBlank()) "" else "$publicUrl/mcp"

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Android MCP Server", style = MaterialTheme.typography.headlineMedium)
        Text("خادم MCP واتصال HTTPS تلقائي")

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("التشخيص الذكي", style = MaterialTheme.typography.titleLarge)
                Text("يفحص حالة الخادم والنفق والاتصال والمكتبات وسجل الأعطال المحفوظ.")
                Button(onClick = {
                    val report = DiagnosticsManager.createFullReport(context)
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Android MCP Server - Full Diagnostics")
                        putExtra(Intent.EXTRA_TEXT, report)
                    }
                    context.startActivity(Intent.createChooser(share, "إرسال تقرير التشخيص"))
                }, modifier = Modifier.fillMaxWidth()) { Text("إنشاء التقرير الكامل ومشاركته") }
                Text("اضغط مرة واحدة، ثم اختر ChatGPT أو البريد أو الحفظ لإرسال التقرير.", style = MaterialTheme.typography.bodySmall)
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = if (running) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (running) "● خادم MCP يعمل" else "● خادم MCP متوقف", style = MaterialTheme.typography.titleLarge)
                Text(if (running) "الخدمة تعمل على الهاتف" else "ابدأ الاتصال لتشغيل الخادم")
                if (error.isNotBlank()) Text("خطأ الخادم: $error", color = MaterialTheme.colorScheme.error)
            }
        }

        Text("عنوان الاتصال العام", style = MaterialTheme.typography.titleMedium)
        Text(if (tunnelRunning) "● الاتصال الخارجي جاهز" else "● جارٍ انتظار عنوان الاتصال")
        if (endpoint.isNotBlank()) {
            Text(endpoint, fontFamily = FontFamily.Monospace)
            Button(onClick = { copy("MCP HTTPS URL", endpoint) }, modifier = Modifier.fillMaxWidth()) {
                Text("نسخ عنوان MCP")
            }
        } else {
            Text("سيظهر العنوان هنا تلقائياً بعد نجاح إنشاء النفق.")
        }

        Button(
            onClick = { startAutomaticConnection() },
            modifier = Modifier.fillMaxWidth(),
            enabled = !tunnelRunning
        ) { Text(if (publicUrl.isBlank()) "إنشاء اتصال وعنوان تلقائياً" else "إنشاء عنوان جديد") }

        Button(
            onClick = {
                context.startService(Intent(context, CloudflareTunnelService::class.java).setAction(CloudflareTunnelService.ACTION_STOP))
                message = "تم طلب إيقاف الاتصال الخارجي"
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = tunnelRunning || publicUrl.isNotBlank()
        ) { Text("إيقاف الاتصال الخارجي") }

        if (tunnelError.isNotBlank()) Text("تفاصيل الاتصال: $tunnelError", color = MaterialTheme.colorScheme.error)

        Text("رمز المصادقة", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = token, onValueChange = {}, readOnly = true, singleLine = true,
            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { showToken = !showToken }) {
                Text(if (showToken) "إخفاء الرمز" else "إظهار الرمز")
            }
            Button(onClick = { copy("Bearer Token", token) }) { Text("نسخ الرمز") }
            TextButton(onClick = {
                token = tokenStore.rotate()
                if (running) {
                    context.stopService(Intent(context, ServerService::class.java))
                    startServer()
                }
                message = "تم إنشاء رمز مصادقة جديد"
            }) { Text("تغيير الرمز") }
        }

        Button(
            onClick = {
                if (endpoint.isBlank()) message = "أنشئ الاتصال أولاً حتى يظهر العنوان"
                else copy("MCP connection", "URL: $endpoint\nAuthorization: Bearer $token")
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("نسخ بيانات الاتصال كاملة") }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = { startServer(); message = "تم طلب تشغيل الخادم" }, modifier = Modifier.weight(1f), enabled = !running) {
                Text("تشغيل الخادم")
            }
            Button(onClick = {
                context.startService(Intent(context, ServerService::class.java).setAction(ServerService.ACTION_STOP))
                message = "تم طلب إيقاف الخادم"
            }, modifier = Modifier.weight(1f), enabled = running) { Text("إيقاف الخادم") }
        }

        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        Text("الأدوات المتاحة", style = MaterialTheme.typography.titleMedium)
        Text("• device_info — معلومات الهاتف وإصدار Android")
        Text("• list_app_files — قائمة ملفات التطبيق الخاصة فقط")
        Text(
            "مهم: العنوان التلقائي من Quick Tunnel مجاني ومؤقت وقد يتغير عند إنشاء اتصال جديد. اختيار اسم ثابت خاص بك يحتاج نطاقاً تملكه وربطه بخدمة DNS؛ لا يمكن ضمان اسم دائم عشوائي دون ذلك. لا تفتح منفذ الهاتف مباشرة على الإنترنت.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}
