<p align="center">
  <a href="README.md">English</a> ·
  <a href="README.hi.md">हिन्दी</a> ·
  <b>मराठी</b> ·
  <a href="README.es.md">Español</a> ·
  <a href="README.fr.md">Français</a>
</p>

# TV Drop

एक हलके (**~70 KB**), झिरो-क्लाउड आणि कोणत्याही थर्ड-पार्टी लायब्ररीशिवाय बनवलेले Android TV अ‍ॅप. याच्या मदतीने तुम्ही **फोटो, मोठे ग्लास नोट्स, काउंटडाउन टायमर, व्हॉइस इंटरकॉम, लाईव्ह टीव्ही स्क्रीनशॉट, वॉलपेपर आणि लिंक्स** थेट तुमच्या टीव्हीवर पाठवू शकता.

- **पाहुण्यांसाठी (फक्त त्याच Wi-Fi वर):** टीव्हीवरील QR कोड स्कॅन करा आणि 4-अंकी सेशन PIN वापरा.
- **मालकासाठी (जगातून कुठूनही):** तुमचा खाजगी **Telegram Bot** जोडा (फक्त तुमच्या numeric User ID साठी लॉक), जो टीव्ही रीस्टार्ट झाल्यावर आपोआप सुरू होतो.

## मुख्य वैशिष्ट्ये

- **री-इंस्टॉलशिवाय बॉट सेटअप:** फोनवर QR पेज उघडा → **Setup** टॅब → तुमचा BotFather टोकन आणि Telegram User ID टाका (4-अंकी TV PIN ने सुरक्षित).
- **एक-टॅप Telegram रिमोट पॅनल (`/panel`):** व्हॉल्यूम, म्यूट, स्क्रीनशॉट (`Snap`), Home, Lobby, YouTube/Netflix/Hotstar/Prime, HUD, हवामान, Aurora अ‍ॅम्बियन्स, Sleep 30m, वॉलपेपर रोटेशन, DNS आणि Guest Lock बटणे.
- **कमांड ऑटोकम्प्लीट:** सर्व 40 कमांड Telegram `setMyCommands` द्वारे आपोआप दिसतात.
- **Private DNS मॅनेजर (`/dns`):** सध्या कोणता DNS सेट आहे ते पहा, AdGuard / Cloudflare / Quad9 / कस्टम DNS बदला, Automatic वर रीसेट करा किंवा बंद/डिलीट करा.
- **वॉलपेपर आणि रोटेशन पिकर (`/wallpaper`, `/walladd`, `/wallrotate`):** क्लिक करायची बटणे (`1m`, `5m`, `10m`, `15m`, `30m`, `1h`, `6h`, `Daily`, `No rotate`) आणि **`↻ Rotate Photo 90°`**.
- **इतर भन्नाट फीचर्स:**
  - मोठे ग्लास नोट्स आणि `/away` ऑटो-क्लियर नोट्स
  - फोटो ड्रॉप, `/slideshow` आणि रीबूटनंतरही टिकणारे `/pin`
  - Telegram व्हॉइस नोट्स थेट टीव्ही स्पीकरवर वाजवा
  - `/say [hi:|en:] <msg>` — **मराठी/हिंदी/इंग्रजी TTS अनाउन्समेंट**
  - `/toast [sec] <msg>` — व्हिडिओ न थांबवता कोपऱ्यात ग्लास बॅनर
  - `/alert <msg>` — फुल-स्क्रीन लाल/निळा पल्सिंग अलर्ट
  - `/hud on | weather | 15 Label | off` — कोपऱ्यात घड्याळ, हवामान किंवा काउंटडाउन
  - `/ambience rain | embers | aurora | clock | off` — अ‍ॅनिमेटेड पार्श्वभूमी
  - `/brief` आणि `/city <name>` — हवामान आणि US AQI ब्रीफिंग (Open-Meteo)
  - `/snap` — लाईव्ह टीव्ही स्क्रीनशॉट थेट Telegram वर *(Netflix/Prime सारखी DRM अ‍ॅप्स ब्लॉक असतात)*
  - **Party DJ Queue** (`/queue`, `/next`, `/qclear`)
  - `/wifi [SSID PASSWORD]` — पाहुण्यांसाठी Wi-Fi QR कार्ड
  - `/lock` / `/unlock` — पाहुण्यांसाठी Wi-Fi ड्रॉप लॉक/अनलॉक
  - `/remind HH:MM <msg>` आणि `/daily HH:MM <msg>` — रिमाइंडर

## दुसऱ्या Android TV / Google TV वर कसे वापरायचे

Android 8.0+ असलेल्या कोणत्याही Android TV किंवा Google TV वर चालते.

1. **ADB चालू करा:** `Settings → System → About → Build` वर 7 वेळा टॅप करा → **Developer options** मध्ये **USB debugging** किंवा **Wireless debugging** चालू करा.
2. **इंस्टॉल करा:**
   ```bash
   adb connect <TV_IP>:5555
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```
3. **परवानग्या द्या:**
   ```bash
   adb shell pm grant com.suraj.tvdrop android.permission.POST_NOTIFICATIONS
   adb shell pm grant com.suraj.tvdrop android.permission.WRITE_SECURE_SETTINGS
   adb shell appops set com.suraj.tvdrop SYSTEM_ALERT_WINDOW allow
   adb shell appops write-settings
   adb shell dumpsys deviceidle whitelist +com.suraj.tvdrop
   ```
   - `/snap` साठी: `Settings → Accessibility` मध्ये **TV Drop Snapshot** चालू करा.
   - `/say` साठी: **Speech Services by Google** (`com.google.android.tts`) चालू ठेवा.
4. **Telegram बॉट जोडा:** `@BotFather` वरून बॉट तयार करा आणि `@userinfobot` वरून User ID घ्या → **TV Drop** उघडा → QR स्कॅन करा → **Setup** टॅबमध्ये सेव्ह करा.
5. **सुरक्षा:** सेटअप पूर्ण झाल्यावर **Wireless debugging** आणि **USB debugging** बंद करा आणि **Revoke USB debugging authorizations** वर टॅप करा.

## परवाना

MIT
