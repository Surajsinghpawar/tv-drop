<p align="center">
  <a href="README.md">English</a> ·
  <a href="README.hi.md">हिन्दी</a> ·
  <a href="README.mr.md">मराठी</a> ·
  <b>Español</b> ·
  <a href="README.fr.md">Français</a>
</p>

# TV Drop

Una aplicación ligera (**~70 KB**), sin nube y sin librerías externas para Android TV que te permite enviar **fotos, notas de cristal gigantes, temporizadores, mensajes de voz, capturas en vivo, fondos de pantalla y enlaces** directamente a tu televisor.

- **Invitados (mismo Wi-Fi):** Escanea el código QR en el TV e introduce el PIN temporal de 4 caracteres.
- **Propietario (desde cualquier lugar):** Conecta tu propio **bot privado de Telegram** (bloqueado estrictamente a tu User ID numérico), con inicio automático al encender el TV.

## Funciones principales

- **Configuración del bot sin reinstalar:** Abre la página QR en tu teléfono → pestaña **Setup** → pega tu token de BotFather y tu User ID de Telegram (protegido por el PIN de 4 caracteres).
- **Panel remoto en un toque (`/panel`):** Botones en Telegram para Volumen, Silencio, Captura (`Snap`), Inicio, Lobby, YouTube/Netflix/Hotstar/Prime, HUD, Clima, Aurora, Temporizador de sueño, Rotación de fondo, DNS y Bloqueo de invitados.
- **Autocompletado de comandos:** Registra automáticamente los 40 comandos mediante `setMyCommands`.
- **Gestor de Private DNS (`/dns`):** Consulta el DNS actual, cambia a AdGuard / Cloudflare / Quad9 / personalizado, restablece a Automático o desactívalo.
- **Selector de rotación de fondo (`/wallpaper`, `/walladd`, `/wallrotate`):** Botones (`1m`, `5m`, `10m`, `15m`, `30m`, `1h`, `6h`, `Diario`, `Sin rotación`) y **`↻ Rotate Photo 90°`** (funciona incluso con fondos ya configurados).
- **Más funciones:** Notas con expiración (`/away`), notas de voz tipo intercom, voz TTS en hindi/inglés (`/say`), banners flotantes sin interrumpir (`/toast`), alerta pulsante (`/alert`), reloj/clima flotante (`/hud`), escenas GPU (`/ambience`), resumen de clima y AQI (`/brief`, `/city`), captura en vivo (`/snap` — bloqueada en apps DRM como Netflix), cola DJ (`/queue`, `/next`), QR Wi-Fi para invitados (`/wifi`), bloqueos de invitados (`/lock`, `/unlock`) y recordatorios (`/remind`, `/daily`).

## Usar en otro Android TV / Google TV

Compatible con cualquier Android TV o Google TV con **Android 8.0+**.

1. Activa **Opciones de desarrollador** (7 toques en **Compilación**) y enciende **Depuración USB** o **Depuración inalámbrica**.
2. Conéctate e instala:
   ```bash
   adb connect <TV_IP>:5555
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```
3. Concede los permisos opcionales:
   ```bash
   adb shell pm grant com.suraj.tvdrop android.permission.POST_NOTIFICATIONS
   adb shell pm grant com.suraj.tvdrop android.permission.WRITE_SECURE_SETTINGS
   adb shell appops set com.suraj.tvdrop SYSTEM_ALERT_WINDOW allow
   adb shell appops write-settings
   adb shell dumpsys deviceidle whitelist +com.suraj.tvdrop
   ```
   - Para `/snap`: activa **TV Drop Snapshot** en **Ajustes → Accesibilidad**.
   - Para `/say`: asegúrate de que **Speech Services by Google** esté habilitado.
4. Abre **TV Drop**, escanea el QR, ve a la pestaña **Setup** y guarda tu Token de `@BotFather` y User ID de `@userinfobot`.
5. Al terminar, desactiva **Depuración inalámbrica** y **Depuración USB** y revoca las autorizaciones por seguridad.

## Licencia

MIT
