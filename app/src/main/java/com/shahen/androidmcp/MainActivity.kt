package com.shahen.androidmcp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val callback = intent.data ?: return
        if (callback.scheme != "androidmcp") return
        lifecycleScope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    val client = CloudflareOAuthClient(this@MainActivity)
                    val access = client.handleRedirect(callback)
                    client.loadAccounts(access).size
                }
                Toast.makeText(this@MainActivity, "تم ربط Cloudflare؛ عدد الحسابات: $count", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, e.message ?: "فشل ربط Cloudflare", Toast.LENGTH_LONG).show()
            }
        }
    }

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

private fun startServiceForSavedFixedTunnel(context: Context, prefs: android.content.SharedPreferences) {
    prefs.edit().putString(CloudflareTunnelService.KEY_TUNNEL_MODE, CloudflareTunnelService.MODE_NAMED).apply()
    val server = Intent(context, ServerService::class.java).setAction(ServerService.ACTION_START)
    if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(server) else context.startService(server)
    val tunnel = Intent(context, CloudflareTunnelService::class.java).setAction(CloudflareTunnelService.ACTION_START_NAMED)
    if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(tunnel) else context.startService(tunnel)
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
    var showToken by remember { mutableStateOf(false) }
    var fixedHostname by remember { mutableStateOf(prefs.getString(CloudflareTunnelService.KEY_FIXED_HOSTNAME, "") ?: "") }
    var cloudflareTunnelToken by remember { mutableStateOf(TunnelTokenStore(context).get()) }
    var connectionMode by remember { mutableStateOf(CloudflareTunnelService.MODE_NAMED) }
    var running by remember { mutableStateOf(prefs.getBoolean(ServerService.KEY_RUNNING, false)) }
    var error by remember { mutableStateOf(prefs.getString(ServerService.KEY_ERROR, "") ?: "") }
    var message by remember { mutableStateOf("") }
    var cloudflareLinked by remember { mutableStateOf(CloudflareOAuthClient(context).savedAccessToken() != null) }

    LaunchedEffect(Unit) {
        val savedHost = prefs.getString(CloudflareTunnelService.KEY_FIXED_HOSTNAME, "").orEmpty()
        val savedTunnelToken = TunnelTokenStore(context).get()
        if (savedHost.isNotBlank() && savedTunnelToken.isNotBlank() &&
            !prefs.getBoolean(CloudflareTunnelService.KEY_TUNNEL_ACTIVE, false)) {
            startServiceForSavedFixedTunnel(context, prefs)
        }
        while (true) {
            running = prefs.getBoolean(ServerService.KEY_RUNNING, false)
            error = prefs.getString(ServerService.KEY_ERROR, "") ?: ""
            tunnelRunning = prefs.getBoolean(CloudflareTunnelService.KEY_TUNNEL_RUNNING, false)
            tunnelActive = prefs.getBoolean(CloudflareTunnelService.KEY_TUNNEL_ACTIVE, false)
            tunnelError = prefs.getString(CloudflareTunnelService.KEY_TUNNEL_ERROR, "") ?: ""
            tunnelLog = prefs.getString(CloudflareTunnelService.KEY_TUNNEL_LOG, "") ?: ""
            publicUrl = prefs.getString(CloudflareTunnelService.KEY_PUBLIC_URL, "") ?: ""
            cloudflareLinked = CloudflareOAuthClient(context).savedAccessToken() != null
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

    fun saveAndStartFixedTunnel() {
        val hostname = fixedHostname.trim().removePrefix("https://").removeSuffix("/")
        val extracted = TunnelTokenStore.extractAndValidate(cloudflareTunnelToken)
        if (!hostname.contains(".") || hostname.contains("/") || hostname.contains(" ")) {
            message = "أدخل اسم النطاق الكامل الذي أعددته في Cloudflare، مثل mcp.example.com"
            return
        }
        if (extracted == null) {
            message = "رمز Cloudflare Tunnel غير صالح؛ الصق رمز Named Tunnel من لوحة Cloudflare"
            return
        }
        TunnelTokenStore(context).save(extracted)
        prefs.edit()
            .putString(CloudflareTunnelService.KEY_FIXED_HOSTNAME, hostname)
            .putString(CloudflareTunnelService.KEY_PUBLIC_URL, "https://$hostname")
            .putString(CloudflareTunnelService.KEY_TUNNEL_MODE, CloudflareTunnelService.MODE_NAMED)
            .putBoolean(CloudflareTunnelService.KEY_TUNNEL_RUNNING, false)
            .apply()
        connectionMode = CloudflareTunnelService.MODE_NAMED
        startServer()
        val intent = Intent(context, CloudflareTunnelService::class.java)
            .setAction(CloudflareTunnelService.ACTION_START_NAMED)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        message = "تم حفظ إعداد النطاق الثابت؛ جارٍ اتصال Cloudflare به"
    }

    val endpoint = if (publicUrl.isBlank()) "" else "$publicUrl/mcp"

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Android MCP Server", style = MaterialTheme.typography.headlineMedium)
        Text("خادم MCP بعنوان نطاق ثابت")

        Card(colors = CardDefaults.cardColors(containerColor = if (running) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (running) "● خادم MCP يعمل" else "● خادم MCP متوقف", style = MaterialTheme.typography.titleLarge)
                Text(if (running) "الخدمة تعمل على الهاتف" else "ابدأ الاتصال لتشغيل الخادم")
                if (error.isNotBlank()) Text("خطأ الخادم: $error", color = MaterialTheme.colorScheme.error)
            }
        }

        Text("حساب Cloudflare", style = MaterialTheme.typography.titleMedium)
        Text(if (cloudflareLinked) "● الحساب مرتبط" else "اربط حساب Cloudflare لإدارة النفق تلقائياً من التطبيق.")
        Button(onClick = {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, CloudflareOAuthClient(context).authorizationUri()))
            } catch (e: Exception) {
                message = e.message ?: "تعذر بدء تسجيل الدخول"
            }
        }, modifier = Modifier.fillMaxWidth(), enabled = !cloudflareLinked) {
            Text(if (cloudflareLinked) "Cloudflare مرتبط" else "ربط حساب Cloudflare")
        }

        Text("العنوان الثابت فقط", style = MaterialTheme.typography.titleMedium)
        Text("إعداد النطاق الثابت", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = fixedHostname, onValueChange = { fixedHostname = it }, singleLine = true,
                label = { Text("النطاق العام في Cloudflare") },
                placeholder = { Text("mcp.example.com") }, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = cloudflareTunnelToken, onValueChange = { cloudflareTunnelToken = it }, singleLine = true,
                label = { Text("رمز Cloudflare Named Tunnel") },
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
            )
            Text("أنشئ Named Tunnel في حساب Cloudflare، واربط Public Hostname بالنطاق أعلاه وبالخدمة http://localhost:8765، ثم الصق رمز النفق هنا. يحتفظ التطبيق بالرمز مشفراً على الهاتف.", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { saveAndStartFixedTunnel() }, modifier = Modifier.fillMaxWidth()) {
                Text("حفظ النطاق والاتصال به دائماً")
        }
        Text("عنوان الاتصال العام", style = MaterialTheme.typography.titleMedium)
        Text(if (tunnelRunning) "● النفق متصل فعلياً" else if (publicUrl.isNotBlank()) "● العنوان محفوظ؛ النفق غير متصل حالياً" else "● لا يوجد عنوان اتصال بعد")
        if (endpoint.isNotBlank()) {
            Text(endpoint, fontFamily = FontFamily.Monospace)
            Button(onClick = { copy("MCP HTTPS URL", endpoint) }, modifier = Modifier.fillMaxWidth()) {
                Text("نسخ عنوان MCP")
            }
        } else {
            Text("سيظهر العنوان هنا تلقائياً بعد نجاح إنشاء النفق.")
        }

        Button(
            onClick = {
                context.startService(Intent(context, CloudflareTunnelService::class.java).setAction(CloudflareTunnelService.ACTION_STOP))
                message = "تم طلب إيقاف الاتصال الخارجي"
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = tunnelActive || tunnelRunning || publicUrl.isNotBlank()
        ) { Text("إيقاف الاتصال الخارجي") }

        if (tunnelError.isNotBlank()) Text("تفاصيل الاتصال: $tunnelError", color = MaterialTheme.colorScheme.error)
        if (tunnelLog.isNotBlank()) {
            Text("سجل تشخيص النفق", style = MaterialTheme.typography.titleSmall)
            Text(tunnelLog, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { copy("Cloudflare tunnel diagnostic log", tunnelLog) }) {
                Text("نسخ سجل الخطأ")
            }
        }

        Text("رمز مصادقة MCP", style = MaterialTheme.typography.titleMedium)
        Text("هذا رمز حماية مستقل عن عنوان النطاق ورمز Cloudflare. Claude يحتاج العنوان الثابت مع هذا الرمز في ترويسة Authorization: Bearer. يمكنك إبقاؤه كما هو أو تغييره من زر تغيير الرمز؛ عند تغييره يجب تحديث الرمز في إعداد Claude أيضاً.", style = MaterialTheme.typography.bodySmall)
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
                    context.startService(Intent(context, ServerService::class.java).setAction(ServerService.ACTION_RESTART))
                }
                message = "تم إنشاء رمز مصادقة جديد؛ أُعيد تشغيل خادم MCP بالرمز الجديد"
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
        Text("• battery_status — مستوى البطارية وحالة الشحن")
        Text("• network_status — حالة الاتصال ونوع الشبكة دون كشف معرفاتها")
        Text("• app_info — معلومات إصدار تطبيق MCP")
        Text("• list_app_files — قائمة ملفات التطبيق الخاصة فقط")
        Text(
            "العنوان هنا لا يُنشأ عشوائياً. أدخل نطاقاً تملكه أو نطاقاً تملك صلاحية DNS عليه، وأكمل ربطه بـ Cloudflare Named Tunnel. سيعيد التطبيق استخدام النطاق نفسه عند كل تشغيل؛ تغيير النطاق يتم من هذه الخانة فقط.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}
