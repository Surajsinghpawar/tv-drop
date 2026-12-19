<p align="center">
  <b>English</b> ·
  <a href="README.hi.md">हिन्दी</a> ·
  <a href="README.mr.md">मराठी</a> ·
  <a href="README.es.md">Español</a> ·
  <a href="README.fr.md">Français</a>
</p>

# TV Drop

<p align="center">
  <img src="screenshot.jpg" width="48%" alt="TV Drop lobby on Sony BRAVIA Android TV" />
  <img src="screenshot-timer.jpg" width="48%" alt="TV Drop live countdown timer on Sony BRAVIA Android TV" />
</p>

A lightweight (**~70 KB**), zero-cloud, zero-third-party-library Android TV app that lets you beam **photos, giant glass notes, countdown timers, voice intercom notes, live TV screenshots, wallpapers, and links** straight to your TV.

- **Guests (same Wi-Fi only):** Scan the on-TV QR code and enter the rotating 4-character session PIN.
- **Owner (from anywhere):** Connect your own private **Telegram Bot** (strictly locked to your numeric User ID) with auto-start on boot.

Works great standalone on any Android TV / Google TV (Android 8+), and integrates with [CleanYourTV](https://github.com/Gathin23/cleanyourtv) as a module card and live Home wallpaper controller.

## Features

- **No-Reinstall Bot Setup:** Open the QR web page on your phone → **Setup** tab → enter your BotFather token & numeric Telegram User ID (protected by the TV's 4-char session PIN). Rotate revoked tokens anytime without rebuilding!
- **One-Tap Telegram Remote Panel (`/panel`):** Inline buttons for Volume, Mute, Snap, Home, Lobby, streaming apps, HUD, Weather Briefing, Aurora ambience, Sleep Timer, Wallpaper Rotation, DNS, and Guest Lock.
- **Command Autocomplete:** Automatically registers all 40 commands via Telegram `setMyCommands`.
- **Private DNS Manager (`/dns`):** View current Private DNS mode/host, switch between AdGuard / Cloudflare / Quad9 / custom hostname, reset to Automatic, or turn Off/delete — via Telegram or the local Wi-Fi **Setup** tab.
- **Wallpaper & Rotation Picker (`/wallpaper`, `/walladd`, `/wallrotate`):** Set a single Home wallpaper or build an auto-rotating gallery with clickable inline buttons (`1m`, `5m`, `10m`, `15m`, `30m`, `1h`, `6h`, `Daily`, `No rotate`) plus **`↻ Rotate Photo 90°`** (even on an already-set wallpaper).
- **Beaming & Effects:**
  - Giant glass notes (with `#midnight`, `#aurora`, `#sunset`, `#ember`, `#obsidian` moods) & `/away` auto-expiring notes
  - Full-screen resized photo drops, `/slideshow`, and `/pin` persistence across reboots
  - Voice note / audio **Intercom** playback on TV speakers
  - `/say [hi:|en:] <msg>` **Hindi or English TTS** announcer
  - `/toast [sec] <msg>` non-interrupting corner glass banner over any app
  - `/alert <msg>` full-screen pulsing red/blue neon alert + double chime
  - `/hud on | weather | 15 Label | off` tiny floating corner clock / weather / countdown pill
  - `/ambience rain | embers | aurora | clock | off` lightweight GPU-drawn ambient scenes
  - `/brief` & `/city <name>` live Open-Meteo Weather & US AQI briefing (no API key)
  - `/snap` live TV screenshot via zero-key-filter `SnapService` *(DRM apps like Netflix/Prime block capture)*
  - **Party DJ Queue** (`/queue`, `/next`, `/qclear` + guest QR queue button)
  - `/wifi [SSID PASSWORD]` scannable Guest Wi-Fi QR card
  - `/lock` / `/unlock` guest Wi-Fi uploads
  - `/remind HH:MM <msg>` / `/daily HH:MM <msg>` persistent scheduled banners

## Permissions

| Permission | Why |
|---|---|
| `INTERNET` | Local Wi-Fi QR web app while open + outbound HTTPS long-polling to Telegram & Open-Meteo. |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC` | Keeps the owner-only Telegram listener alive on Android 14. |
| `POST_NOTIFICATIONS` | Quiet minimal foreground service notification on Android 13+. |
| `RECEIVE_BOOT_COMPLETED` | Resumes the owner-only background listener after a TV reboot. |
| `SYSTEM_ALERT_WINDOW` | Draws non-interrupting `/toast` & `/hud` overlays and brings TV Drop forward for full-screen drops. |
| `WRITE_SECURE_SETTINGS` | Optional ADB-granted permission for `/dns` and writing wallpapers into CleanYourTV's `ThemeProvider`. |
| `SnapService` (`canTakeScreenshot`) | Optional screenshot-only accessibility service for `/snap` — does **not** filter keys or read UI events. |

## Build & Install

Requires JDK 17 and Android SDK 34:

```bash
./gradlew testReleaseUnitTest assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
adb shell pm grant com.suraj.tvdrop android.permission.POST_NOTIFICATIONS
adb shell pm grant com.suraj.tvdrop android.permission.WRITE_SECURE_SETTINGS
adb shell appops set com.suraj.tvdrop SYSTEM_ALERT_WINDOW allow
adb shell appops write-settings
adb shell dumpsys deviceidle whitelist +com.suraj.tvdrop
```

Optional: to enable `/snap`, turn on **TV Drop Snapshot** under **Settings → Accessibility**.

Open **TV Drop** on your TV, scan the QR code with your phone, open the **Setup** tab, and paste your BotFather token and numeric Telegram User ID. *(You can also supply compile-time defaults via git-ignored `telegram.local.properties` — see `telegram.local.properties.example`.)*

## Use on Another Android TV / Google TV

Works on **any Android TV or Google TV running Android 8.0 (API 26) or newer** — Sony, TCL, Xiaomi, Hisense, Philips, Nvidia Shield, Chromecast with Google TV, etc.

### Step 1 — Enable ADB on the New TV
1. Open **Settings → System → About** (or **Device Preferences → About**) and tap **Build** 7 times to unlock **Developer options**.
2. Open **Developer options** and turn on **USB debugging** (or **Wireless debugging** on Google TV).
3. Note the TV's **IP address** under **Settings → Network & Internet**.

### Step 2 — Connect & Install TV Drop
On your computer (inside this cloned repo, after building with `./gradlew assembleRelease` — or with your own built `app-release.apk`):

```bash
# If using USB debugging (port 5555):
adb connect <TV_IP>:5555

# OR if using Wireless debugging (pair once):
adb pair <TV_IP>:<PAIRING_PORT> <PAIRING_CODE>
adb connect <TV_IP>:<CONNECT_PORT>

# Install TV Drop:
adb install -r app/build/outputs/apk/release/app-release.apk
```

### Step 3 — Grant Optional Permissions (Recommended)
Run these once so every feature works seamlessly (including after reboots):

```bash
adb shell pm grant com.suraj.tvdrop android.permission.POST_NOTIFICATIONS
adb shell pm grant com.suraj.tvdrop android.permission.WRITE_SECURE_SETTINGS
adb shell appops set com.suraj.tvdrop SYSTEM_ALERT_WINDOW allow
adb shell appops write-settings
adb shell dumpsys deviceidle whitelist +com.suraj.tvdrop
```

- **For `/snap` (live screenshots):** On the TV, open **Settings → Accessibility** and enable **TV Drop Snapshot** (does **not** filter remote keys or affect volume repeat).
- **For `/say` (TTS voice):** Make sure **Speech Services by Google** (`com.google.android.tts`) is enabled on the TV.

### Step 4 — Connect Your Telegram Bot (No Rebuild Needed!)
1. In Telegram, create a bot via **`@BotFather`** → `/newbot` and copy the **Bot Token**.
2. Get your numeric **User ID** from **`@userinfobot`**.
3. Open **TV Drop** on the new TV → scan the QR code with your phone → tap the **Setup** tab.
4. Paste your **Bot Token** and **Owner User ID**, then tap **Save & Restart Bot**.
5. Send **`/panel`** to your bot in Telegram — all 40 commands autocomplete automatically!

> **Using multiple TVs?** Create one separate Telegram bot per TV (e.g., `LivingRoomTVBot`, `BedroomTVBot`) so each TV has its own dedicated remote chat!

### Step 5 — Standalone vs. CleanYourTV Launcher
- **Standalone (any launcher):** Local Wi-Fi QR beaming, Telegram owner remote (`/panel`, `/toast`, `/say`, `/alert`, `/hud`, `/snap`, `/ambience`, `/brief`, `/queue`, `/away`, `/vol`, `/mute`, `/app`, `/sleep`, `/wifi`, `/dns`, `/remind`, `/daily`) all work identically.
- **With [CleanYourTV](https://github.com/Gathin23/cleanyourtv):** Also adds the Home screen **TV Drop** module card and live Home wallpaper switching/rotation (`/wallpaper`, `/walladd`, `/wallrotate`, `/wallclear`).

### Step 6 — Close ADB for Security
When finished, turn **Wireless debugging** and **USB debugging** **Off** on the TV and tap **Revoke USB debugging authorizations**.

## Privacy & Security

- Zero credentials are included in this repository.
- Your bot token is stored privately in `SharedPreferences` on the TV (only a masked tail like `••••••abcd` is ever returned by the local API).
- The local Wi-Fi server requires a rotating 4-character session PIN shown on the TV screen.
- Telegram commands are strictly locked to your numeric User ID in private chat; all other users and groups are silently ignored.

## License

MIT
