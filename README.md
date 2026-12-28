# Android MCP Server

An Android application that hosts a user-controlled Model Context Protocol (MCP) endpoint on the phone.

## Current milestone: 0.1.0

- Native Android app built with Kotlin and Jetpack Compose.
- Start/stop foreground service for the local MCP server.
- JSON-RPC endpoint at `POST /mcp` using the Streamable HTTP transport pattern.
- Bearer-token authentication; token is encrypted at rest with Android Keystore.
- Initial tools: `device_info` and `list_app_files` (app-private directory only).
- GitHub Actions builds a debug APK.

## Build

Requires JDK 17, Android SDK 35, and Gradle 8.9.

```bash
gradle assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## Connect

1. Start the server in the app.
2. Find the phone's LAN IP address in Android Wi-Fi settings.
3. Configure an MCP client to send POST requests to `http://PHONE_LAN_IP:8765/mcp`.
4. Set the HTTP header `Authorization: Bearer YOUR_TOKEN` using the token displayed in the app.

The initial build is intended for a trusted local network. Do not expose port 8765 directly to the public internet. Remote access requires a separately configured secure tunnel or VPN.

## Security and platform limits

- The server binds to all network interfaces so trusted devices on the same LAN can connect.
- The bearer token is encrypted at rest using Android Keystore.
- File listing is restricted to this app's private files directory.
- Android permissions and platform restrictions remain in force. This app does not provide unrestricted control of the phone.

## Roadmap

1. Validate MCP interoperability and add protocol tests.
2. Add user-approved camera, microphone, and media tools.
3. Add configurable secure remote connectivity.
4. Improve connection status, audit log, and token rotation.
5. Test on Android 15 devices and optimize background behavior.
