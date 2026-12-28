# Android MCP Server

An Android application that runs its own Model Context Protocol (MCP) server on the phone. The MCP server is not hosted by Claude and does not require a separate MCP cloud server.

## Architecture

- **Android app:** hosts the MCP HTTP endpoint locally and keeps it running in a user-started Android foreground service.
- **Cloudflare Quick Tunnel:** optionally exposes the local endpoint through an HTTPS URL. Cloudflare forwards traffic; the MCP server and its tools still run on the phone.
- **MCP client (for example, Claude):** connects to the HTTPS endpoint using the URL and bearer token shown in the app, then discovers and calls the tools implemented by this app.

The app uses a normal Android activity. Leaving or hiding the activity does not intentionally stop the foreground services. Android, battery-management settings, network loss, and force-stop behavior can still interrupt background execution.

## Current milestone: 0.1.0

- Native Android app built with Kotlin and Jetpack Compose.
- Foreground service for the local MCP server.
- JSON-RPC endpoint at `POST /mcp`.
- Bearer-token authentication; token is encrypted at rest with Android Keystore.
- Initial tools: `device_info` and `list_app_files` (app-private directory only).
- Optional Cloudflare Quick Tunnel integration for remote HTTPS access.
- GitHub Actions builds a debug APK and verifies the packaged ARM64 tunnel executable.

## Build

Requires JDK 17, Android SDK 35, and Gradle 8.9.

```bash
gradle assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## Connect a remote MCP client

1. Open the app and start the server and Quick Tunnel.
2. Wait until the app displays the public HTTPS address.
3. Copy the MCP endpoint and bearer token from the app.
4. Configure the MCP client to use the endpoint and send the HTTP header `Authorization: Bearer YOUR_TOKEN`.
5. The client can discover only the tools that this app actually implements and exposes.

Quick Tunnel addresses are temporary and may change after a new tunnel is created. A stable custom hostname requires a domain and a configured Cloudflare Named Tunnel. The app does not create a permanent hostname automatically.

## Security and platform limits

- The endpoint requires a bearer token. Treat the token like a password and do not publish it.
- The current tool set is intentionally narrow. It does not provide unrestricted access to Android or general remote control of the phone.
- File listing is restricted to this app's private files directory.
- Additional Android capabilities must be implemented as explicit tools, with Android runtime permissions and user approval where appropriate.
- Do not expose the local HTTP port directly to the public internet; use the authenticated tunnel or a trusted private network.

## Roadmap

1. Verify the CI build and test MCP client interoperability.
2. Harden the Streamable HTTP transport and request validation.
3. Improve tunnel lifecycle, recovery, and connection status reporting.
4. Add carefully permission-scoped Android tools with user consent.
5. Test on Android 15 devices and optimize background behavior.
6. Add optional Named Tunnel setup for users who own a domain.
