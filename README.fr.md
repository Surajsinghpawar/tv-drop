<p align="center">
  <a href="README.md">English</a> ·
  <a href="README.hi.md">हिन्दी</a> ·
  <a href="README.mr.md">मराठी</a> ·
  <a href="README.es.md">Español</a> ·
  <b>Français</b>
</p>

# TV Drop

Une application Android TV ultra-légère (**~70 Ko**), sans cloud et sans dépendance externe, pour envoyer **photos, notes géantes en verre, minuteurs, messages vocaux, captures d'écran en direct, fonds d'écran et liens** directement sur votre téléviseur.

- **Invités (même Wi-Fi uniquement) :** Scannez le QR code affiché sur la TV avec le code PIN temporaire à 4 caractères.
- **Propriétaire (depuis n'importe où) :** Connectez votre **bot Telegram privé** (verrouillé sur votre User ID numérique), avec démarrage automatique au boot.

## Fonctionnalités

- **Configuration du bot sans réinstaller :** Scannez le QR code → onglet **Setup** → saisissez votre token BotFather et votre User ID Telegram (protégé par le PIN à 4 caractères).
- **Télécommande Telegram en un clic (`/panel`) :** Boutons inline pour Volume, Muet, Capture (`Snap`), Accueil, Lobby, YouTube/Netflix/Hotstar/Prime, HUD, Météo, Aurore, Veille 30m, Rotation du fond, DNS et Verrouillage invités.
- **Autocomplétion des commandes :** Enregistre automatiquement les 40 commandes via `setMyCommands`.
- **Gestionnaire Private DNS (`/dns`) :** Affiche le DNS actuel, bascule vers AdGuard / Cloudflare / Quad9 / personnalisé, réinitialise en Automatique ou désactive/supprime.
- **Sélecteur de rotation du fond (`/wallpaper`, `/walladd`, `/wallrotate`) :** Boutons (`1m`, `5m`, `10m`, `15m`, `30m`, `1h`, `6h`, `Quotidien`, `Sans rotation`) + **`↻ Rotate Photo 90°`**.
- **Et plus encore :** Notes temporaires (`/away`), interphone vocal, synthèse vocale TTS (`/say`), bannières flottantes discrètes (`/toast`), alerte plein écran (`/alert`), horloge/météo flottante (`/hud`), ambiances GPU (`/ambience`), météo et AQI (`/brief`, `/city`), captures d'écran (`/snap` — bloqué sur les apps DRM comme Netflix), file DJ (`/queue`, `/next`), QR Wi-Fi invités (`/wifi`), verrouillage invités (`/lock`, `/unlock`) et rappels (`/remind`, `/daily`).

## Installer sur une autre Android TV / Google TV

Fonctionne sur tout appareil **Android TV / Google TV 8.0+**.

1. Activez les **Options pour les développeurs** (7 appuis sur **Numéro de build**) puis activez **Débogage USB** ou **Débogage sans fil**.
2. Connectez-vous et installez :
   ```bash
   adb connect <TV_IP>:5555
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```
3. Accordez les permissions optionnelles :
   ```bash
   adb shell pm grant com.suraj.tvdrop android.permission.POST_NOTIFICATIONS
   adb shell pm grant com.suraj.tvdrop android.permission.WRITE_SECURE_SETTINGS
   adb shell appops set com.suraj.tvdrop SYSTEM_ALERT_WINDOW allow
   adb shell appops write-settings
   adb shell dumpsys deviceidle whitelist +com.suraj.tvdrop
   ```
   - Pour `/snap` : activez **TV Drop Snapshot** dans **Paramètres → Accessibilité**.
   - Pour `/say` : laissez **Speech Services by Google** activé.
4. Ouvrez **TV Drop**, scannez le QR code, ouvrez l'onglet **Setup**, collez votre token `@BotFather` et votre User ID `@userinfobot`.
5. Pensez à désactiver le débogage et révoquer les autorisations ADB une fois terminé.

## Licence

MIT
