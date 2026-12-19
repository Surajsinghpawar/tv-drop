# TV Drop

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

## Privacy & Security

- Zero credentials are included in this repository.
- Your bot token is stored privately in `SharedPreferences` on the TV (only a masked tail like `••••••abcd` is ever returned by the local API).
- The local Wi-Fi server requires a rotating 4-character session PIN shown on the TV screen.
- Telegram commands are strictly locked to your numeric User ID in private chat; all other users and groups are silently ignored.

## License

MIT
