package com.shahen.androidmcp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL
import java.util.Locale

@Composable
fun NetworkLaboratory() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf("example.com") }
    var port by remember { mutableStateOf("443") }
    var report by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("جاهز للفحص") }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("مختبر الشبكة المتكامل", style = MaterialTheme.typography.titleLarge)
        Text("يفحص اتصال الهاتف والشبكة والمسارات المتاحة، ثم يختبر TCP إلى العنوان الذي تحدده.")
        OutlinedTextField(
            value = target, onValueChange = { target = it.trim() },
            label = { Text("عنوان الهدف (اسم نطاق أو IP)") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = port, onValueChange = { port = it.filter(Char::isDigit).take(5) },
            label = { Text("منفذ TCP للاختبار") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = {
                val portNumber = port.toIntOrNull()
                if (target.isBlank() || portNumber == null || portNumber !in 1..65535) {
                    status = "أدخل عنواناً صحيحاً ومنفذاً بين 1 و65535."
                } else {
                    running = true
                    status = "جارٍ فحص الشبكة…"
                    scope.launch {
                        report = runNetworkDiagnostics(context, target, portNumber)
                        status = "اكتمل الفحص. راجع التقرير قبل مشاركته."
                        running = false
                    }
                }
            },
            enabled = !running,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (running) "جارٍ الفحص…" else "فحص شامل للشبكة") }

        Text(status, color = MaterialTheme.colorScheme.primary)
        if (report.isNotBlank()) {
            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("التقرير الكامل", style = MaterialTheme.typography.titleMedium)
                    Text(
                        report,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Network diagnostic report", report))
                            status = "تم نسخ التقرير كاملاً."
                        }) { Text("نسخ التقرير") }
                        TextButton(onClick = { report = "" }) { Text("مسح") }
                    }
                }
            }
        }
        Text(
            "تنبيه: فحص TCP الصادر لا يثبت إمكانية الوصول الوارد إلى الهاتف. اختبار الوصول من الإنترنت يحتاج خادماً خارجياً مخصصاً. لا يرسل المختبر بيانات تطبيقاتك أو محتوياتها.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary
        )
    }
}

private suspend fun runNetworkDiagnostics(context: Context, target: String, port: Int): String =
    withContext(Dispatchers.IO) {
        val lines = mutableListOf<String>()
        fun add(label: String, value: String) { lines += "$label: $value" }
        add("Network Laboratory", "Android MCP Server")
        add("Timestamp", java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(java.util.Date()))
        add("Android", "SDK ${Build.VERSION.SDK_INT} / ${Build.VERSION.RELEASE}")
        add("Target", "$target:$port (TCP connect only)")

        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork
            if (network == null) {
                add("Active network", "لا توجد شبكة نشطة")
                return@withContext lines.joinToString("\n")
            }
            val caps = cm.getNetworkCapabilities(network)
            val lp = cm.getLinkProperties(network)
            add("Network handle", network.toString())
            add("Transport", buildList {
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) add("Wi-Fi")
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true) add("Cellular")
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) add("Ethernet")
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) add("VPN")
                if (isEmpty()) add("Unknown")
            }.joinToString(", "))
            add("Internet capability", (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true).toString())
            add("Validated internet", (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true).toString())
            add("Metered", (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true).toString())
            add("Link interface", lp?.interfaceName ?: "غير متاح")
            add("MTU", lp?.mtu?.toString() ?: "غير متاح")
            add("Local addresses", lp?.linkAddresses?.joinToString { it.toString() } ?: "غير متاح")
            add("DNS servers", lp?.dnsServers?.joinToString { it.hostAddress ?: it.toString() } ?: "غير متاح")
            add("Routes / gateways", lp?.routes?.joinToString("\n  ") { route ->
                "${route.destination} via ${route.gateway?.hostAddress ?: "on-link"}"
            } ?: "غير متاح")

            val localV4 = lp?.linkAddresses?.map { it.address }?.filterIsInstance<Inet4Address>()?.firstOrNull()
            val externalV4 = fetchText("https://api.ipify.org")
            val externalV6 = fetchText("https://api6.ipify.org")
            add("Public IPv4", externalV4.ifBlank { "تعذر الاكتشاف" })
            add("Public IPv6", externalV6.ifBlank { "غير متاح أو تعذر الاكتشاف" })
            add("Local IPv4", localV4?.hostAddress ?: "غير متاح")
            val local = localV4?.hostAddress
            val classification = when {
                local == null || externalV4.isBlank() -> "غير محسوم"
                isCarrierGradeNat(local) -> "عنوان محلي ضمن نطاق CGNAT (100.64.0.0/10)؛ مؤشر قوي على CGNAT"
                isPrivateV4(local) -> "عنوان IPv4 خاص؛ يوجد NAT أعلى الشبكة غالباً، وقد يكون CGNAT أو راوتر محلياً"
                local == externalV4 -> "العنوان المحلي يطابق العام؛ لا يظهر NAT IPv4 في هذه المقارنة"
                else -> "العنوان المحلي يختلف عن العام؛ توجد ترجمة/بوابة أعلى المسار"
            }
            add("NAT / CGNAT assessment", classification)

            val dnsStart = System.currentTimeMillis()
            val resolved = try { InetAddress.getAllByName(target).map { it.hostAddress ?: it.toString() }.distinct() }
            catch (e: Exception) { listOf("DNS FAILED: ${e.javaClass.simpleName}: ${e.message}") }
            add("DNS lookup", resolved.joinToString(", "))
            add("DNS lookup time", "${System.currentTimeMillis() - dnsStart} ms")

            val attempts = mutableListOf<Long>()
            var successes = 0
            repeat(3) {
                val start = System.nanoTime()
                try {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(target, port), 3500)
                    }
                    successes++
                    attempts += (System.nanoTime() - start) / 1_000_000
                } catch (_: Exception) { }
            }
            add("TCP reachability", "$successes/3 successful connections to $target:$port")
            add("TCP connect latency", if (attempts.isEmpty()) "فشل/انتهت مهلة جميع المحاولات" else attempts.joinToString(" ms, ", postfix = " ms"))
            add("TCP connect loss", "${3 - successes}/3 failed connection attempts (ليس ICMP packet loss)")

            val interfaces = try {
                NetworkInterface.getNetworkInterfaces()?.toList()?.joinToString("\n") { ni ->
                    "${ni.name}: up=${ni.isUp}, loopback=${ni.isLoopback}, addresses=${ni.inetAddresses.toList().joinToString { it.hostAddress ?: "" }}"
                } ?: "غير متاح"
            } catch (e: Exception) { "غير متاح: ${e.message}" }
            add("Network interfaces", interfaces)
            add("Traceroute", "غير منفذ في هذا الإصدار؛ جدول المسارات أعلاه هو ما يتيحه Android API دون صلاحيات ICMP/raw sockets.")
            add("External inbound test", "غير منفذ: يتطلب خادم Probe خارجي نملكه ليبدأ اتصالاً وارداً إلى الهاتف. نجاح TCP الصادر لا يثبت الوصول الوارد.")
            add("Limitations", "قد تحجب الشبكة بعض الطلبات أو تفرض VPN/Proxy/CGNAT. عدم ظهور IPv6 لا يعني بالضرورة عدم دعم الشبكة له.")
        } catch (e: Exception) {
            add("Diagnostic error", "${e.javaClass.simpleName}: ${e.message}")
        }
        lines.joinToString("\n")
    }

private fun fetchText(url: String): String = try {
    URL(url).openConnection().apply {
        connectTimeout = 4500
        readTimeout = 4500
        setRequestProperty("User-Agent", "Android-MCP-Network-Lab/1.0")
    }.getInputStream().bufferedReader().use { it.readText().trim() }.take(200)
} catch (_: Exception) { "" }

private fun isCarrierGradeNat(ip: String): Boolean {
    val parts = ip.split(".").mapNotNull { it.toIntOrNull() }
    return parts.size == 4 && parts[0] == 100 && parts[1] in 64..127
}

private fun isPrivateV4(ip: String): Boolean {
    val p = ip.split(".").mapNotNull { it.toIntOrNull() }
    if (p.size != 4) return false
    return p[0] == 10 ||
        (p[0] == 172 && p[1] in 16..31) ||
        (p[0] == 192 && p[1] == 168) ||
        (p[0] == 169 && p[1] == 254)
}
