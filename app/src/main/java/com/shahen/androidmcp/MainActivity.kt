package com.shahen.androidmcp


import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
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

private const val QUICK_AUTOSTART_PREF = "quick_tunnel_auto_start"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7301)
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
    var tunnelActive by remember { mutableStateOf(prefs.getBoolean(CloudflareTunnelService.KEY_TUNNEL_ACTIVE, false)) }
    var tunnelError by remember { mutableStateOf(prefs.getString(CloudflareTunnelService.KEY_TUNNEL_ERROR, "") ?: "") }
    var tunnelLog by remember { mutableStateOf(prefs.getString(CloudflareTunnelService.KEY_TUNNEL_LOG, "") ?: "") }
    var running by remember { mutableStateOf(prefs.getBoolean(ServerService.KEY_RUNNING, false)) }
    var error by remember { mutableStateOf(prefs.getString(ServerService.KEY_ERROR, "") ?: "") }
    var showToken by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    fun startServer() {
        prefs.edit().putInt(ServerService.KEY_PORT, 8765).apply()
        val intent = Intent(context, ServerService::class.java).setAction(ServerService.ACTION_START)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
    }

    fun startQuickTunnel() {
        prefs.edit()
            .putString(CloudflareTunnelService.KEY_TUNNEL_MODE, CloudflareTunnelService.MODE_QUICK)
            .putBoolean(QUICK_AUTOSTART_PREF, true)
            .putBoolean(CloudflareTunnelService.KEY_TUNNEL_RUNNING, false)
            .putString(CloudflareTunnelService.KEY_TUNNEL_ERROR, "")
            .apply()
        startServer()
        val intent = Intent(context, CloudflareTunnelService::class.java)
            .setAction(CloudflareTunnelService.ACTION_START_QUICK)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        message = "بدأ تشغيل خادم MCP والنفق المجاني؛ انتظر ظهور العنوان."
    }

    fun copy(label: String, value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        message = "تم نسخ $label"
    }

    LaunchedEffect(Unit) {
        if (prefs.getBoolean(QUICK_AUTOSTART_PREF, true) &&
            !prefs.getBoolean(CloudflareTunnelService.KEY_TUNNEL_ACTIVE, false)) {
            startServer()
            val intent = Intent(context, CloudflareTunnelService::class.java)
                .setAction(CloudflareTunnelService.ACTION_START_QUICK)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }
        while (true) {
            running = prefs.getBoolean(ServerService.KEY_RUNNING, false)
            error = prefs.getString(ServerService.KEY_ERROR, "") ?: ""
            tunnelRunning = prefs.getBoolean(CloudflareTunnelService.KEY_TUNNEL_RUNNING, false)
            tunnelActive = prefs.getBoolean(CloudflareTunnelService.KEY_TUNNEL_ACTIVE, false)
            tunnelError = prefs.getString(CloudflareTunnelService.KEY_TUNNEL_ERROR, "") ?: ""
            tunnelLog = prefs.getString(CloudflareTunnelService.KEY_TUNNEL_LOG, "") ?: ""
            publicUrl = prefs.getString(CloudflareTunnelService.KEY_PUBLIC_URL, "") ?: ""
            delay(1000)
        }
    }

    val endpoint = if (publicUrl.isBlank()) "" else "$publicUrl/mcp"
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Android MCP Server", style = MaterialTheme.typography.headlineMedium)
        Text("اتصال مجاني بعنوان Quick Tunnel متغير")

        Card(colors = CardDefaults.cardColors(
            containerColor = if (running) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer
        )) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (running) "● خادم MCP يعمل" else "● خادم MCP متوقف", style = MaterialTheme.typography.titleLarge)
                Text(if (running) "الخادم يعمل محلياً على الهاتف" else "ابدأ الاتصال لتشغيل الخادم")
                if (error.isNotBlank()) Text("خطأ الخادم: $error", color = MaterialTheme.colorScheme.error)
            }
        }

        Text("إبقاء الخادم بالخلفية", style = MaterialTheme.typography.titleMedium)
        Text("اسمح للتطبيق بالعمل دون قيود بطارية، وعلى HONOR فعّل التشغيل التلقائي والسماح بالنشاط في الخلفية من إعدادات تشغيل التطبيقات. الإشعار الدائم وقفل المعالج يساعدان على استمرار النفق، لكنهما لا يمنعان النظام من إيقافه قسراً.")
        Button(onClick = {
            try {
                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                message = "اختر Android MCP Server واسمح بعدم تحسين البطارية إن ظهر ضمن القائمة"
            } catch (_: Exception) {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + context.packageName)))
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("فتح إعدادات استثناء البطارية") }

        Text("اتصال الإنترنت", style = MaterialTheme.typography.titleMedium)
        Text("اضغط تشغيل الاتصال. سيبدأ الهاتف خادم MCP ثم ينشئ Cloudflare Quick Tunnel مجانياً دون حساب Cloudflare أو شراء نطاق. العنوان عشوائي وقد يتغير عند إعادة إنشاء النفق.")
        Button(onClick = { startQuickTunnel() }, modifier = Modifier.fillMaxWidth(), enabled = !tunnelActive) {
            Text(if (tunnelActive) "الاتصال قيد التشغيل" else "تشغيل الاتصال التلقائي")
        }

        Text("عنوان MCP الحالي", style = MaterialTheme.typography.titleMedium)
        Text(
            if (tunnelRunning) "● النفق متصل فعلياً"
            else if (publicUrl.isNotBlank()) "العنوان الأخير محفوظ، لكن النفق غير متصل حالياً"
            else "بانتظار عنوان النفق…"
        )
        if (endpoint.isNotBlank()) {
            Text(endpoint, fontFamily = FontFamily.Monospace)
            Button(onClick = { copy("عنوان MCP", endpoint) }, modifier = Modifier.fillMaxWidth()) {
                Text("نسخ عنوان MCP")
            }
        }

        if (tunnelError.isNotBlank()) Text("تفاصيل الاتصال: $tunnelError", color = MaterialTheme.colorScheme.error)
        if (tunnelLog.isNotBlank()) {
            Text("سجل تشخيص الاتصال", style = MaterialTheme.typography.titleSmall)
            Text(tunnelLog, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { copy("سجل التشخيص", tunnelLog) }) { Text("نسخ سجل الخطأ") }
        }

        Text("حماية اتصال MCP", style = MaterialTheme.typography.titleMedium)
        Text("يحتفظ التطبيق برمز مصادقة عشوائي ومشفّر على الهاتف. عنوان النفق وحده ليس حماية؛ لذلك لا نكشف أدوات الهاتف للآخرين إذا عرفوا الرابط فقط.")
        OutlinedTextField(
            value = token, onValueChange = {}, readOnly = true, singleLine = true,
            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { showToken = !showToken }) {
                Text(if (showToken) "إخفاء الرمز" else "إظهار الرمز")
            }
            Button(onClick = { copy("رمز مصادقة MCP", token) }) { Text("نسخ رمز المصادقة") }
            TextButton(onClick = {
                token = tokenStore.rotate()
                if (running) context.startService(Intent(context, ServerService::class.java).setAction(ServerService.ACTION_RESTART))
                message = "تم تغيير رمز المصادقة وإعادة تشغيل الخادم"
            }) { Text("تغيير الرمز") }
        }

        Button(
            onClick = {
                if (endpoint.isBlank()) message = "انتظر حتى يظهر عنوان MCP أولاً"
                else copy("بيانات اتصال MCP", "URL: $endpoint\nAuthorization: Bearer $token")
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("نسخ بيانات الاتصال لـ Claude") }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = { startServer(); message = "تم طلب تشغيل خادم MCP" }, modifier = Modifier.weight(1f), enabled = !running) {
                Text("تشغيل الخادم")
            }
            Button(onClick = {
                context.startService(Intent(context, ServerService::class.java).setAction(ServerService.ACTION_STOP))
                message = "تم طلب إيقاف خادم MCP"
            }, modifier = Modifier.weight(1f), enabled = running) { Text("إيقاف الخادم") }
        }

        Button(onClick = {
            prefs.edit().putBoolean(QUICK_AUTOSTART_PREF, false).apply()
            context.startService(Intent(context, CloudflareTunnelService::class.java).setAction(CloudflareTunnelService.ACTION_STOP))
            message = "تم طلب إيقاف النفق وإلغاء إعادة تشغيله التلقائية"
        }, modifier = Modifier.fillMaxWidth(), enabled = tunnelActive || tunnelRunning) {
            Text("إيقاف النفق")
        }

        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        NetworkLaboratory()\n\n        Text("أدوات MCP المتاحة", style = MaterialTheme.typography.titleMedium)
        Text("• device_info — معلومات الهاتف وإصدار Android")
        Text("• battery_status — مستوى البطارية وحالة الشحن")
        Text("• network_status — حالة الاتصال ونوع الشبكة")
        Text("• app_info — معلومات التطبيق")
        Text("• list_app_files — ملفات مساحة التطبيق الخاصة فقط")
        Text("ملاحظة: Quick Tunnel عنوانه مؤقت وليس ثابتاً. عند تغيّره حدّث عنوان الاتصال في Claude. يحتاج Claude أيضاً إلى إرسال ترويسة Authorization: Bearer مع رمز المصادقة.")
    }
}
