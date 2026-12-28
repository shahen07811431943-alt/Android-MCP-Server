package com.shahen.androidmcp

import android.content.Intent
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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val token = TokenStore(this).getOrCreate()
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Dashboard(
                        token = token,
                        onStart = {
                            val intent = Intent(this, ServerService::class.java).setAction(ServerService.ACTION_START)
                            startForegroundService(intent)
                        },
                        onStop = {
                            val intent = Intent(this, ServerService::class.java).setAction(ServerService.ACTION_STOP)
                            startService(intent)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun Dashboard(token: String, onStart: () -> Unit, onStop: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Android MCP Server", style = MaterialTheme.typography.headlineMedium)
        Text("الإصدار الأولي 0.1.0", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        Text("عنوان الاتصال على الشبكة المحلية")
        Text("http://IP-الهاتف:8765/mcp", style = MaterialTheme.typography.bodyLarge)
        Text("رمز المصادقة (Bearer Token)")
        Text(token, style = MaterialTheme.typography.bodySmall)
        Text("الأدوات المتاحة")
        Text("• device_info — معلومات الجهاز")
        Text("• list_app_files — ملفات التطبيق الخاصة")
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = onStart, modifier = Modifier.weight(1f)) { Text("تشغيل الخادم") }
            Button(onClick = onStop, modifier = Modifier.weight(1f)) { Text("إيقاف الخادم") }
        }
        Text(
            "الأمان: الاتصال الحالي مخصص للشبكة المحلية. لا تفتح المنفذ على الإنترنت مباشرة. " +
                "يُخزّن رمز المصادقة مشفراً باستخدام Android Keystore."
        )
    }
}
