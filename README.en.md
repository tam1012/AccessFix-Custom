# AccessFix

[Việt](README.md) | **English**

AccessFix lets you reach websites that your ISP blocks by domain name (LinkedIn, Quora, Medium, Reddit, BBC…) **without a VPN**: no IP change, no traffic sent to any server, and no slowdown for everything else.

| | Windows | Android |
|---|---|---|
| Requirements | Windows 10/11, run the `.exe`, nothing to install | Android 10 or newer |
| Download | `AccessFix.exe` from [Releases](https://github.com/tam1012/AccessFix-Custom/releases) | `AccessFix-Android.apk` from [Releases](https://github.com/tam1012/AccessFix-Custom/releases) |
| Usage | On/off switch, minimizes to the system tray | On/off switch, runs in the background with a notification |

> **Disclaimer:** this tool only processes traffic on your own device. You are responsible for complying with local laws and regulations when using it.

## How it works

Domain-name blocking works by having the network "read" the site name inside the handshake of an encrypted (TLS) connection. AccessFix does three things:

1. **Resolves the site's IP address over an encrypted channel** (DNS-over-HTTPS to Cloudflare and Google) so it cannot be misdirected, then tries each address in turn until one connects.
2. **Only for sites on your list**, the handshake packet is **split into several pieces** sent separately, so the filter cannot reassemble the site name. Every other site and app goes straight through, untouched.
3. On **Android**, the app borrows the system's VPN slot to capture traffic and handle it on the device. It does not encrypt, does not change your IP, and sends nothing anywhere.

## Windows

### Usage

1. Open **`AccessFix.exe`**.
2. Use the big toggle to turn bypassing **on or off** at any time.
3. To add a site, type a domain (`reddit.com`) or paste a full URL, then click **Add domain** (or press `Enter`). Quick-add buttons cover LinkedIn, Quora, Medium, Reddit, BBC, Telegram and Discord.
4. The **Test** button measures each site right on the panel.
5. Keep the app running, or click **Hide to tray**.

Your browser's network settings return to default when you turn it **off**, exit the app, or shut down Windows. No Administrator rights, no DNS changes on your machine.

Command-line switches:

- `AccessFix.exe --minimized` — start hidden in the tray with bypassing enabled.
- `AccessFix.exe --reset` — restore Windows proxy settings to default, then exit.

### Building

Double-click **`build.bat`** (it uses the C# compiler bundled with Windows 10/11), or use the .NET SDK:

```powershell
dotnet build src/AccessFix.csproj -c Release
```

## Android

### Installation

Download `AccessFix-Android.apk` from [Releases](https://github.com/tam1012/AccessFix-Custom/releases) and open it to install. Android may ask you to allow installation from unknown sources.

### Usage

1. If another VPN app is running, turn it off: Android allows only one app to use the VPN slot at a time.
2. Open **AccessFix**, flip the **Enable bypass** switch and accept the VPN connection request. A VPN icon appears in the status bar.
3. Open your browser and visit the blocked site. Only sites on your list go through the splitter; everything else goes straight through.
4. **Bypassed apps (banking…)**: pick the apps that should skip AccessFix entirely. Turn AccessFix off and on again to apply.
5. The **Test** button next to each site reports "bypass OK" with a timing when the path works.

When you are done, just flip the switch off: the app stops completely and the system goes back to normal.

Split modes: keep **mode 3** (default). If a site does not load, try mode 2 or 4 and press **Test** again.

While AccessFix is on, the browser's "fast" protocol (QUIC, UDP port 443) is blocked so that the browser uses TCP, where the splitter does its job. Because of this, some apps may be slower on their first connection.

### Building

- **Android Studio:** open the `android` folder and choose *Build > Build APK(s)*. This build is signed with the debug key: installable, but not a release build.
- **Command line:** you need JDK 17+, the Android SDK (including NDK 28.2.13676358) and Gradle 9.6+:

  ```bash
  cd android
  gradle assembleRelease
  ```

- **On Windows:** double-click `android\build.bat` if a `toolchain\` folder (JDK, Android SDK and Gradle) sits next to it. The result is `android\dist\AccessFix-Android.apk`.
- **Signing with your own key:** create `android\keystore\keystore.properties` with the keys `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. When this file exists, release builds are signed with your key.

## Repository layout

```
AccessFix.exe            Windows app (portable, nothing to install)
build.bat                Rebuilds the Windows app
src/                     Windows source code (C#)
android/                 Android app
  app/                   Java sources, UI resources and the native library
  build.bat              Rebuilds the Android app
  tools/selftest/        Tool to exercise the core on a desktop computer
```

## License and credits

- AccessFix source code is released under the [MIT License](LICENSE).
- The Android app uses [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel) (v2.20.0) and its bundled libraries, licensed under MIT.
