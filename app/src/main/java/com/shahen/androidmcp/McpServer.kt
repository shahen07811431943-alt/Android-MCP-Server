package com.shahen.androidmcp

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class McpServer(
    private val context: Context,
    private val token: String,
    private val port: Int = 8765
) {
    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    fun start() {
        if (server != null) return
        server = embeddedServer(CIO, host = "0.0.0.0", port = port) {
            routing {
                post("/mcp") {
                    val auth = call.request.headers["Authorization"]
                    if (auth != "Bearer $token") {
                        call.respond(HttpStatusCode.Unauthorized, "Unauthorized")
                        return@post
                    }
                    val request = runCatching { JSONObject(call.receiveText()) }.getOrNull()
                    if (request == null) {
                        call.respond(HttpStatusCode.BadRequest, "Invalid JSON")
                        return@post
                    }
                    val id = request.opt("id")
                    val method = request.optString("method")
                    if (method.startsWith("notifications/")) {
                        call.respond(HttpStatusCode.Accepted)
                        return@post
                    }
                    val response = when (method) {
                        "initialize" -> jsonRpc(id, JSONObject()
                            .put("protocolVersion", "2025-03-26")
                            .put("capabilities", JSONObject().put("tools", JSONObject()))
                            .put("serverInfo", JSONObject().put("name", "android-mcp-server").put("version", "0.1.0")))
                        "ping" -> jsonRpc(id, JSONObject())
                        "tools/list" -> jsonRpc(id, JSONObject().put("tools", toolDefinitions()))
                        "tools/call" -> handleToolCall(id, request.optJSONObject("params") ?: JSONObject())
                        else -> errorResponse(id, -32601, "Method not found")
                    }
                    call.respondText(response.toString(), contentType = io.ktor.http.ContentType.Application.Json)
                }
            }
        }.start(wait = false)
    }

    fun stop() {
        server?.stop(250, 500)
        server = null
    }

    private fun toolDefinitions() = JSONArray()
        .put(JSONObject()
            .put("name", "device_info")
            .put("description", "Get basic Android device and app information.")
            .put("inputSchema", JSONObject().put("type", "object").put("properties", JSONObject()).put("additionalProperties", false)))
        .put(JSONObject()
            .put("name", "list_app_files")
            .put("description", "List files in this app's private files directory only.")
            .put("inputSchema", emptyObjectSchema()))
        .put(JSONObject()
            .put("name", "battery_status")
            .put("description", "Get the current battery percentage and charging state.")
            .put("inputSchema", emptyObjectSchema()))
        .put(JSONObject()
            .put("name", "network_status")
            .put("description", "Get network connectivity and transport type without exposing network identifiers.")
            .put("inputSchema", emptyObjectSchema()))
        .put(JSONObject()
            .put("name", "app_info")
            .put("description", "Get this MCP app's package, version, and Android SDK target information.")
            .put("inputSchema", emptyObjectSchema()))

    private fun emptyObjectSchema() = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject())
        .put("additionalProperties", false)

    private fun handleToolCall(id: Any?, params: JSONObject): JSONObject {
        val name = params.optString("name")
        val result = when (name) {
            "device_info" -> JSONObject()
                .put("manufacturer", Build.MANUFACTURER)
                .put("model", Build.MODEL)
                .put("androidVersion", Build.VERSION.RELEASE)
                .put("sdkInt", Build.VERSION.SDK_INT)
                .put("appPackage", context.packageName)
            "list_app_files" -> {
                val files = JSONArray()
                context.filesDir.listFiles()?.sortedBy { it.name }?.forEach {
                    files.put(JSONObject().put("name", it.name).put("directory", it.isDirectory).put("sizeBytes", it.length()))
                }
                JSONObject().put("directory", "app-private-files").put("items", files)
            }
            "battery_status" -> {
                val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                val percent: Any = if (level >= 0 && scale > 0) (level * 100) / scale else JSONObject.NULL
                JSONObject()
                    .put("levelPercent", percent)
                    .put("charging", status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
                    .put("statusCode", status)
            }
            "network_status" -> {
                val connectivity = context.getSystemService(ConnectivityManager::class.java)
                val network = connectivity.activeNetwork
                val capabilities = network?.let { connectivity.getNetworkCapabilities(it) }
                val transports = JSONArray()
                if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) transports.put("wifi")
                if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true) transports.put("cellular")
                if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) transports.put("ethernet")
                if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) transports.put("vpn")
                JSONObject()
                    .put("connected", capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true)
                    .put("validated", capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
                    .put("transports", transports)
            }
            "app_info" -> {
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
                JSONObject()
                    .put("packageName", context.packageName)
                    .put("versionName", info.versionName ?: "")
                    .put("versionCode", versionCode)
                    .put("targetSdk", context.applicationInfo.targetSdkVersion)
                    .put("minSdk", context.applicationInfo.minSdkVersion)
            }
            else -> return errorResponse(id, -32602, "Unknown tool: $name")
        }
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", result.toString()))
        return jsonRpc(id, JSONObject().put("content", content).put("isError", false))
    }

    private fun jsonRpc(id: Any?, result: JSONObject) =
        JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result)

    private fun errorResponse(id: Any?, code: Int, message: String) =
        JSONObject().put("jsonrpc", "2.0").put("id", id)
            .put("error", JSONObject().put("code", code).put("message", message))
}
