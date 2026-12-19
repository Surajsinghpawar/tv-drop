<p align="center">
  <a href="README.md">English</a> ·
  <b>हिन्दी</b> ·
  <a href="README.mr.md">मराठी</a> ·
  <a href="README.es.md">Español</a> ·
  <a href="README.fr.md">Français</a>
</p>

# TV Drop

एक हल्का (**~70 KB**), ज़ीरो-क्लाउड, बिना किसी थर्ड-पार्टी लाइब्रेरी वाला Android TV ऐप, जिससे आप **फ़ोटो, बड़े ग्लास नोट्स, काउंटडाउन टाइमर, वॉइस इंटरकॉम, लाइव टीवी स्क्रीनशॉट, वॉलपेपर और लिंक** सीधे अपने टीवी पर भेज सकते हैं।

- **मेहमान (सिर्फ़ एक ही Wi-Fi पर):** टीवी पर दिखने वाले QR कोड को स्कैन करें और 4-अंकों वाला सेशन PIN डालें।
- **मालिक (दुनिया में कहीं से भी):** अपना निजी **Telegram Bot** जोड़ें (सिर्फ़ आपकी numeric User ID के लिए लॉक), जो टीवी रीबूट होने पर भी अपने आप शुरू होता है।

## मुख्य फ़ीचर्स

- **बिना री-इंस्टॉल बॉट सेटअप:** अपने फ़ोन पर QR पेज खोलें → **Setup** टैब → अपना BotFather टोकन और Telegram User ID डालें (4-अंकों के TV PIN से सुरक्षित)। कभी भी टोकन बदलने के लिए ऐप रीबूट/री-इंस्टॉल करने की ज़रूरत नहीं!
- **एक-टैप Telegram रिमोट पैनल (`/panel`):** वॉल्यूम, म्यूट, स्क्रीनशॉट (`Snap`), Home, Lobby, YouTube/Netflix/Hotstar/Prime, HUD, Weather Briefing, Aurora ambience, Sleep 30m, Wallpaper Rotation, DNS और Guest Lock बटन।
- **कमांड ऑटोकम्प्लीट:** सभी 40 कमांड Telegram `setMyCommands` के ज़रिए अपने आप रजिस्टर होते हैं।
- **Private DNS मैनेजर (`/dns`):** अभी कौन-सा DNS सेट है देखें, AdGuard / Cloudflare / Quad9 / कस्टम DNS पर बदलें, Automatic पर रीसेट करें या बंद/डिलीट करें।
- **वॉलपेपर और रोटेशन पिकर (`/wallpaper`, `/walladd`, `/wallrotate`):** क्लिक करने वाले बटन (`1m`, `5m`, `10m`, `15m`, `30m`, `1h`, `6h`, `Daily`, `No rotate`) और **`↻ Rotate Photo 90°`** (पहले से सेट वॉलपेपर पर भी काम करता है)।
- **इंटरकॉम और इफ़ेक्ट्स:**
  - बड़े ग्लास नोट्स और `/away` ऑटो-एक्सपायर नोट्स
  - फ़ोटो ड्रॉप, `/slideshow` और रीबूट के बाद भी बने रहने वाले `/pin`
  - Telegram वॉइस नोट्स सीधे टीवी स्पीकर पर प्ले करें
  - `/say [hi:|en:] <msg>` — **हिन्दी या अंग्रेज़ी में बोलकर सुनाएं (TTS)**
  - `/toast [sec] <msg>` — बिना वीडियो रोके कोने में ग्लास बैनर
  - `/alert <msg>` — फुल-स्क्रीन लाल/नीला पल्सिंग अलर्ट + आवाज़
  - `/hud on | weather | 15 Label | off` — कोने में घड़ी, मौसम या काउंटडाउन
  - `/ambience rain | embers | aurora | clock | off` — एनिमेटेड बैकग्राउंड सीन
  - `/brief` और `/city <name>` — मौसम और US AQI ब्रीफ़िंग (Open-Meteo, बिना API key)
  - `/snap` — लाइव टीवी स्क्रीनशॉट सीधे Telegram पर *(DRM ऐप्स जैसे Netflix/Prime ब्लॉक रहते हैं)*
  - **Party DJ Queue** (`/queue`, `/next`, `/qclear`)
  - `/wifi [SSID PASSWORD]` — मेहमानों के लिए Wi-Fi QR कार्ड
  - `/lock` / `/unlock` — मेहमानों के लिए Wi-Fi ड्रॉप लॉक/अनलॉक
  - `/remind HH:MM <msg>` और `/daily HH:MM <msg>` — रिमाइंडर

## दूसरे Android TV / Google TV पर कैसे इस्तेमाल करें

Android 8.0+ वाले किसी भी Android TV या Google TV (Sony, TCL, Xiaomi, Hisense, Philips, Shield, Chromecast) पर काम करता है।

1. **ADB चालू करें:** `Settings → System → About → Build` पर 7 बार टैप करें → **Developer options** में **USB debugging** या **Wireless debugging** चालू करें।
2. **इंस्टॉल करें:**
   ```bash
   adb connect <TV_IP>:5555
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```
3. **ज़रूरी परमिशन दें:**
   ```bash
   adb shell pm grant com.suraj.tvdrop android.permission.POST_NOTIFICATIONS
   adb shell pm grant com.suraj.tvdrop android.permission.WRITE_SECURE_SETTINGS
   adb shell appops set com.suraj.tvdrop SYSTEM_ALERT_WINDOW allow
   adb shell appops write-settings
   adb shell dumpsys deviceidle whitelist +com.suraj.tvdrop
   ```
   - `/snap` के लिए: `Settings → Accessibility` में **TV Drop Snapshot** चालू करें।
   - `/say` के लिए: **Speech Services by Google** (`com.google.android.tts`) चालू रखें।
4. **Telegram बॉट जोड़ें:** `@BotFather` से बॉट बनाएं और `@userinfobot` से अपनी User ID लें → टीवी पर **TV Drop** खोलें → QR स्कैन करें → **Setup** टैब में डालकर **Save & Restart Bot** दबाएं।
5. **सुरक्षा:** काम पूरा होने पर **Wireless debugging** और **USB debugging** बंद कर दें और **Revoke USB debugging authorizations** दबाएं।

## गोपनीयता और सुरक्षा

- इस रिपॉज़िटरी में कोई भी पासवर्ड, टोकन या User ID शामिल नहीं है।
- बॉट टोकन केवल टीवी के निजी `SharedPreferences` में सेव रहता है।
- Telegram कमांड सिर्फ़ आपकी numeric User ID के लिए काम करते हैं; बाकी सभी मैसेज अपने आप नज़रअंदाज़ हो जाते हैं।

## लाइसेंस

MIT
