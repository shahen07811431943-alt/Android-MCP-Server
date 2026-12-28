# Android MCP Server

An Android application that runs its own Model Context Protocol (MCP) server on the phone. The MCP server is not hosted by Claude and does not require a separate MCP cloud server.

## Architecture

- **Android app:** hosts the MCP HTTP endpoint locally and keeps it running in a user-started Android foreground service.
- **Cloudflare Named Tunnel:** optional stable custom hostname using a domain and tunnel token configured in the user's Cloudflare account. Cloudflare forwards traffic; the MCP server and its tools still run on the phone.
- **MCP client (for example, Claude):** connects to the HTTPS endpoint using the URL and bearer token shown in the app, then discovers and calls the tools implemented by this app.

The app uses a normal Android activity. Leaving or hiding the activity does not intentionally stop the foreground services. Android, battery-management settings, network loss, and force-stop behavior can still interrupt background execution.

## Current milestone: 0.1.0

- Native Android app built with Kotlin and Jetpack Compose.
- Foreground service for the local MCP server.
- JSON-RPC endpoint at `POST /mcp`.
- Bearer-token authentication; token is encrypted at rest with Android Keystore.
- Initial tools: `device_info` and `list_app_files` (app-private directory only).
- Optional Cloudflare Named Tunnel mode with an encrypted tunnel token, saved custom hostname, and automatic reconnect attempts.
- User-controlled MCP bearer-token rotation; the local MCP service restarts to apply the new token.
- GitHub Actions builds a debug APK and verifies the packaged ARM64 tunnel executable.

## Build

Requires JDK 17, Android SDK 35, and Gradle 8.9.

```bash
gradle assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## Connect a remote MCP client

### Stable custom hostname
The current build still requires a Cloudflare Named Tunnel token and hostname to be supplied manually. The next milestone replaces that setup with an in-app Cloudflare OAuth (Authorization Code + PKCE) account connection, zone selection, and automatic tunnel/DNS/hostname provisioning. A Cloudflare OAuth client must first be registered for this Android app; mobile clients use PKCE and must not embed a client secret.

For either mode, configure the MCP client to use the displayed `/mcp` endpoint and send the HTTP header `Authorization: Bearer YOUR_TOKEN`. Rotating this MCP bearer token does not change the public hostname; copy the new token into the MCP client after rotation.

## Security and platform limits

- The endpoint requires a bearer token. Treat the token like a password and do not publish it.
- The current tool set is intentionally narrow. It does not provide unrestricted access to Android or general remote control of the phone.
- File listing is restricted to this app's private files directory.
- Additional Android capabilities must be implemented as explicit tools, with Android runtime permissions and user approval where appropriate.
- Do not expose the local HTTP port directly to the public internet; use the authenticated tunnel or a trusted private network.

## Roadmap

1. Verify the CI build and test MCP client interoperability.
2. Harden the Streamable HTTP transport and request validation.
3. Verify stable Named Tunnel configuration and automatic reconnect behavior on Android 15.
4. Harden the Streamable HTTP transport and request validation.
5. Add carefully permission-scoped Android tools with user consent.
6. Test background behavior and battery-management settings on target devices.
