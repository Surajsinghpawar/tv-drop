package com.suraj.tvdrop;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Minimal pure-Java HTTP/1.1 server running only while MainActivity is alive.
 * No third-party libraries, no background service, no cloud, no telemetry.
 */
final class DropServer {
    interface Listener {
        void onNote(String title, String subtitle, int mood);
        void onExpiringNote(String title, String subtitle, long durationMs, int mood);
        void onPhoto(File photoFile, String caption, int mood);
        void onTimer(String label, long durationMs, int mood);
        void onLink(String url);
        void onQueueLink(String url);
        void onAction(String action);
        void onOwnerUpdate(String token, long ownerId, boolean clear);
        String getOwnerStatusJson();
        void onDnsUpdate(String mode, String specifier);
        int getItemCount();
        int getMood();
        boolean isQrOverlayVisible();
        String getCurrentSummary();
    }

    private static final int[] PORTS = { 8080, 8081, 8082, 8083, 8088, 8090, 0 };
    private static final int MAX_JSON_BYTES = 32 * 1024;
    private static final int MAX_PHOTO_BYTES = 8 * 1024 * 1024;
    private static final String TOKEN_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final File cacheDir;
    private final Listener listener;
    private final String token;
    private final AtomicInteger photoSeq = new AtomicInteger(1);

    private volatile boolean running;
    private ServerSocket serverSocket;
    private ExecutorService pool;
    private int boundPort = -1;
    private String localIp = "";

    DropServer(File cacheDir, Listener listener) {
        this.cacheDir = cacheDir;
        this.listener = listener;
        this.token = makeToken();
    }

    String getToken() {
        return token;
    }

    int getPort() {
        return boundPort;
    }

    String getLocalIp() {
        return localIp;
    }

    String getBaseUrl() {
        if (localIp.isEmpty() || boundPort <= 0) return "";
        return "http://" + localIp + ":" + boundPort;
    }

    String getQrUrl() {
        String base = getBaseUrl();
        return base.isEmpty() ? "" : base + "/?t=" + token;
    }

    boolean start() {
        stop();
        localIp = findLocalIpv4();
        if (localIp.isEmpty()) return false;

        for (int port : PORTS) {
            try {
                ServerSocket ss = new ServerSocket();
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(port));
                serverSocket = ss;
                boundPort = ss.getLocalPort();
                break;
            } catch (IOException ignored) {
            }
        }
        if (serverSocket == null) return false;

        running = true;
        pool = Executors.newFixedThreadPool(4);
        Thread acceptThread = new Thread(this::acceptLoop, "tvdrop-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return true;
    }

    void stop() {
        running = false;
        ServerSocket ss = serverSocket;
        serverSocket = null;
        if (ss != null) {
            try {
                ss.close();
            } catch (IOException ignored) {
            }
        }
        ExecutorService p = pool;
        pool = null;
        if (p != null) {
            p.shutdownNow();
        }
        boundPort = -1;
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = serverSocket.accept();
                socket.setSoTimeout(15000);
                ExecutorService p = pool;
                if (p != null && !p.isShutdown()) {
                    p.execute(() -> handleClient(socket));
                } else {
                    socket.close();
                }
            } catch (IOException e) {
                if (!running) break;
            }
        }
    }

    private void handleClient(Socket socket) {
        try (Socket s = socket) {
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();

            String requestLine = readAsciiLine(in, 4096);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                sendJson(out, 400, errorJson("Bad request"));
                return;
            }
            String method = parts[0].toUpperCase(Locale.US);
            String rawTarget = parts[1];

            String path = rawTarget;
            String query = "";
            int q = rawTarget.indexOf('?');
            if (q >= 0) {
                path = rawTarget.substring(0, q);
                query = rawTarget.substring(q + 1);
            }

            Map<String, String> headers = new HashMap<>();
            for (int i = 0; i < 64; i++) {
                String line = readAsciiLine(in, 4096);
                if (line == null || line.isEmpty()) break;
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(line.substring(0, colon).trim().toLowerCase(Locale.US),
                            line.substring(colon + 1).trim());
                }
            }

            if ("OPTIONS".equals(method)) {
                sendRaw(out, 204, "text/plain", new byte[0]);
                return;
            }

            Map<String, String> queryMap = parseQuery(query);
            String providedToken = headers.get("x-drop-token");
            if (providedToken == null || providedToken.isEmpty()) {
                providedToken = queryMap.get("t");
            }

            if ("GET".equals(method) && ("/".equals(path) || "/index.html".equals(path))) {
                byte[] html = PHONE_HTML.getBytes(StandardCharsets.UTF_8);
                sendRaw(out, 200, "text/html; charset=utf-8", html);
                return;
            }

            if ("GET".equals(method) && "/api/status".equals(path)) {
                if (!tokenMatches(providedToken)) {
                    sendJson(out, 403, errorJson("Invalid session PIN. Rescan the QR code on the TV."));
                    return;
                }
                JSONObject status = new JSONObject();
                status.put("ok", true);
                status.put("count", listener.getItemCount());
                status.put("mood", listener.getMood());
                status.put("qrVisible", listener.isQrOverlayVisible());
                status.put("summary", listener.getCurrentSummary());
                sendJson(out, 200, status.toString());
                return;
            }

            if ("GET".equals(method) && "/api/owner".equals(path)) {
                if (!tokenMatches(providedToken)) {
                    sendJson(out, 403, errorJson("Invalid session PIN. Rescan the QR code on the TV."));
                    return;
                }
                sendJson(out, 200, listener.getOwnerStatusJson());
                return;
            }

            if (!"POST".equals(method)) {
                sendJson(out, 404, errorJson("Not found"));
                return;
            }

            if (!tokenMatches(providedToken)) {
                sendJson(out, 403, errorJson("Invalid session PIN. Rescan the QR code on the TV."));
                return;
            }

            if (DropStore.isGuestsLocked()) {
                sendJson(out, 423, errorJson("Host paused guest drops right now."));
                return;
            }

            long contentLength = parseLongHeader(headers.get("content-length"));
            if (contentLength < 0) {
                sendJson(out, 411, errorJson("Missing Content-Length"));
                return;
            }

            if ("/api/photo".equals(path)) {
                if (contentLength == 0 || contentLength > MAX_PHOTO_BYTES) {
                    sendJson(out, 413, errorJson("Photo too large (max 8 MB)."));
                    return;
                }
                String caption = decodeHeader(headers.get("x-drop-caption"));
                int mood = parseMoodHeader(headers.get("x-drop-mood"), listener.getMood());
                File outFile = new File(cacheDir, "drop_" + System.currentTimeMillis() + "_" + photoSeq.getAndIncrement() + ".img");
                try {
                    streamToFile(in, contentLength, outFile);
                } catch (IOException io) {
                    //noinspection ResultOfMethodCallIgnored
                    outFile.delete();
                    sendJson(out, 400, errorJson("Upload interrupted."));
                    return;
                }
                listener.onPhoto(outFile, trimLen(caption, 140), mood);
                sendJson(out, 200, okJson("Photo beamed to TV!"));
                return;
            }

            if (contentLength > MAX_JSON_BYTES) {
                sendJson(out, 413, errorJson("Request too large."));
                return;
            }

            byte[] bodyBytes = readExact(in, (int) contentLength);
            JSONObject body;
            try {
                body = new JSONObject(new String(bodyBytes, StandardCharsets.UTF_8));
            } catch (Exception e) {
                sendJson(out, 400, errorJson("Invalid JSON payload."));
                return;
            }

            switch (path) {
                case "/api/note": {
                    String title = trimLen(body.optString("title", ""), 160);
                    String subtitle = trimLen(body.optString("subtitle", ""), 220);
                    int mood = body.has("mood") ? DropItem.clampMood(body.optInt("mood", listener.getMood())) : listener.getMood();
                    if (title.isEmpty() && subtitle.isEmpty()) {
                        sendJson(out, 400, errorJson("Type a message first."));
                        return;
                    }
                    if (title.isEmpty()) {
                        title = subtitle;
                        subtitle = "";
                    }
                    int expireMin = Math.max(0, Math.min(720, body.optInt("expireMinutes", 0)));
                    if (expireMin > 0) {
                        listener.onExpiringNote(title, subtitle, expireMin * 60_000L, mood);
                        sendJson(out, 200, okJson("Note beamed (auto-clears in " + expireMin + "m)!"));
                    } else {
                        listener.onNote(title, subtitle, mood);
                        sendJson(out, 200, okJson("Message beamed to TV!"));
                    }
                    return;
                }
                case "/api/timer": {
                    String label = trimLen(body.optString("label", "Timer"), 60);
                    if (label.isEmpty()) label = "Timer";
                    int minutes = body.optInt("minutes", 0);
                    int seconds = body.optInt("seconds", 0);
                    long totalSec = Math.max(0L, minutes * 60L + seconds);
                    if (totalSec < 5 || totalSec > 12 * 3600L) {
                        sendJson(out, 400, errorJson("Set a timer between 5 seconds and 12 hours."));
                        return;
                    }
                    int mood = body.has("mood") ? DropItem.clampMood(body.optInt("mood", listener.getMood())) : listener.getMood();
                    listener.onTimer(label, totalSec * 1000L, mood);
                    sendJson(out, 200, okJson("Timer started on TV!"));
                    return;
                }
                case "/api/link": {
                    String url = body.optString("url", "").trim();
                    if (!isAllowedUrl(url)) {
                        sendJson(out, 400, errorJson("Enter a valid http:// or https:// link."));
                        return;
                    }
                    if (body.optBoolean("queue", false)) {
                        listener.onQueueLink(url);
                        sendJson(out, 200, okJson("Added to Party DJ Queue!"));
                    } else {
                        listener.onLink(url);
                        sendJson(out, 200, okJson("Opening link on TV!"));
                    }
                    return;
                }
                case "/api/action": {
                    String action = body.optString("action", "").trim().toLowerCase(Locale.US);
                    if (action.isEmpty()) {
                        sendJson(out, 400, errorJson("Missing action."));
                        return;
                    }
                    listener.onAction(action);
                    sendJson(out, 200, okJson("Done."));
                    return;
                }
                case "/api/owner": {
                    if (body.optBoolean("clear", false)) {
                        listener.onOwnerUpdate("", 0L, true);
                        sendJson(out, 200, okJson("Telegram bot disconnected."));
                        return;
                    }
                    String newToken = body.optString("token", "").trim();
                    String idStr = body.optString("ownerId", "").trim();
                    if (newToken.isEmpty() || !newToken.contains(":")) {
                        sendJson(out, 400, errorJson("Enter a valid BotFather token (contains ':')."));
                        return;
                    }
                    if (!idStr.matches("\\d+")) {
                        sendJson(out, 400, errorJson("Enter your numeric Telegram User ID."));
                        return;
                    }
                    long newOwnerId = Long.parseLong(idStr);
                    if (newOwnerId <= 0L) {
                        sendJson(out, 400, errorJson("Owner ID must be a positive number."));
                        return;
                    }
                    listener.onOwnerUpdate(newToken, newOwnerId, false);
                    sendJson(out, 200, okJson("Bot credentials saved! Restarting listener…"));
                    return;
                }
                case "/api/dns": {
                    String mode = body.optString("mode", "").trim().toLowerCase(Locale.US);
                    String spec = body.optString("specifier", "").trim();
                    if ("hostname".equals(mode)) {
                        if (spec.isEmpty() || spec.contains(" ") || !spec.contains(".")) {
                            sendJson(out, 400, errorJson("Enter a valid Private DNS hostname (e.g. dns.adguard-dns.com)."));
                            return;
                        }
                        listener.onDnsUpdate("hostname", spec);
                        sendJson(out, 200, okJson("Private DNS set to " + spec));
                    } else if ("opportunistic".equals(mode) || "reset".equals(mode)) {
                        listener.onDnsUpdate("opportunistic", "");
                        sendJson(out, 200, okJson("Private DNS reset to Automatic."));
                    } else if ("off".equals(mode) || "delete".equals(mode)) {
                        listener.onDnsUpdate("off", "");
                        sendJson(out, 200, okJson("Private DNS turned OFF (deleted)."));
                    } else {
                        sendJson(out, 400, errorJson("Invalid DNS mode."));
                    }
                    return;
                }
                default:
                    sendJson(out, 404, errorJson("Unknown endpoint."));
            }
        } catch (Exception ignored) {
        }
    }

    private boolean tokenMatches(String provided) {
        if (provided == null) return false;
        String clean = provided.trim().toUpperCase(Locale.US);
        if (clean.length() != token.length()) return false;
        int diff = 0;
        for (int i = 0; i < token.length(); i++) {
            diff |= (clean.charAt(i) ^ token.charAt(i));
        }
        return diff == 0;
    }

    private static boolean isAllowedUrl(String url) {
        if (url.isEmpty() || url.length() > 1024) return false;
        String lower = url.toLowerCase(Locale.US);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    private static String trimLen(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    private static int parseMoodHeader(String value, int fallback) {
        if (value == null || value.isEmpty()) return fallback;
        try {
            return DropItem.clampMood(Integer.parseInt(value.trim()));
        } catch (NumberFormatException ignored) {
            int idx = DropItem.moodByName(value);
            return idx >= 0 ? idx : fallback;
        }
    }

    private static String decodeHeader(String value) {
        if (value == null || value.isEmpty()) return "";
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (Exception e) {
            return value;
        }
    }

    private static long parseLongHeader(String v) {
        if (v == null || v.isEmpty()) return -1;
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String readAsciiLine(InputStream in, int maxLen) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int prev = -1;
        while (buf.size() < maxLen) {
            int b = in.read();
            if (b == -1) return buf.size() == 0 ? null : buf.toString("ISO-8859-1");
            if (b == '\n') {
                byte[] arr = buf.toByteArray();
                int len = arr.length;
                if (len > 0 && prev == '\r') len--;
                return new String(arr, 0, len, StandardCharsets.ISO_8859_1);
            }
            buf.write(b);
            prev = b;
        }
        throw new IOException("Header line too long");
    }

    private static byte[] readExact(InputStream in, int len) throws IOException {
        byte[] out = new byte[len];
        int off = 0;
        while (off < len) {
            int r = in.read(out, off, len - off);
            if (r < 0) throw new IOException("Unexpected EOF");
            off += r;
        }
        return out;
    }

    private static void streamToFile(InputStream in, long len, File target) throws IOException {
        byte[] buf = new byte[16 * 1024];
        long remaining = len;
        try (FileOutputStream fos = new FileOutputStream(target)) {
            while (remaining > 0) {
                int toRead = (int) Math.min(buf.length, remaining);
                int r = in.read(buf, 0, toRead);
                if (r < 0) throw new IOException("Unexpected EOF");
                fos.write(buf, 0, r);
                remaining -= r;
            }
            fos.flush();
        }
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> map = new HashMap<>();
        if (query == null || query.isEmpty()) return map;
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = decodeHeader(pair.substring(0, eq));
                String v = decodeHeader(pair.substring(eq + 1));
                map.put(k, v);
            }
        }
        return map;
    }

    private static void sendJson(OutputStream out, int code, String json) throws IOException {
        sendRaw(out, code, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendRaw(OutputStream out, int code, String contentType, byte[] body) throws IOException {
        String reason = reasonPhrase(code);
        String header = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.ISO_8859_1));
        if (body.length > 0) out.write(body);
        out.flush();
    }

    private static String reasonPhrase(int code) {
        switch (code) {
            case 200: return "OK";
            case 204: return "No Content";
            case 400: return "Bad Request";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 411: return "Length Required";
            case 413: return "Payload Too Large";
            case 423: return "Locked";
            default: return "Error";
        }
    }

    private static String okJson(String msg) {
        try {
            return new JSONObject().put("ok", true).put("message", msg).toString();
        } catch (Exception e) {
            return "{\"ok\":true}";
        }
    }

    private static String errorJson(String msg) {
        try {
            return new JSONObject().put("ok", false).put("error", msg).toString();
        } catch (Exception e) {
            return "{\"ok\":false}";
        }
    }

    private static String makeToken() {
        SecureRandom rnd = new SecureRandom();
        StringBuilder sb = new StringBuilder(4);
        for (int i = 0; i < 4; i++) {
            sb.append(TOKEN_CHARS.charAt(rnd.nextInt(TOKEN_CHARS.length())));
        }
        return sb.toString();
    }

    static String findLocalIpv4() {
        String fallback = "";
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces == null) return "";
            for (NetworkInterface ni : Collections.list(ifaces)) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                String name = ni.getName().toLowerCase(Locale.US);
                boolean preferred = name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("en");
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && addr.isSiteLocalAddress()) {
                        String ip = addr.getHostAddress();
                        if (ip == null) continue;
                        if (preferred) return ip;
                        if (fallback.isEmpty()) fallback = ip;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    // Self-contained mobile-first Apple TV glass web controller (zero external assets).
    private static final String PHONE_HTML = "<!doctype html><html lang='en'><head>"
            + "<meta charset='utf-8'/>"
            + "<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no'/>"
            + "<meta name='theme-color' content='#070c18'/>"
            + "<title>TV Drop</title>"
            + "<style>"
            + ":root{--bg:#070c18;--card:rgba(255,255,255,.07);--border:rgba(255,255,255,.14);--txt:#f4f7fb;--mut:#9aa6be;--acc:#5aa4ff}"
            + "*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}"
            + "body{margin:0;min-height:100vh;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;"
            + "background:radial-gradient(120% 80% at 10% 0%,#1a3568 0%,transparent 55%),"
            + "radial-gradient(100% 70% at 100% 10%,#331f63 0%,transparent 50%),var(--bg);color:var(--txt);padding:18px 16px 36px}"
            + ".wrap{max-width:480px;margin:0 auto}"
            + ".hdr{display:flex;align-items:center;justify-content:space-between;margin-bottom:16px}"
            + ".brand{display:flex;align-items:center;gap:10px}"
            + ".dot{width:10px;height:10px;border-radius:50%;background:#3fe08f;box-shadow:0 0 12px #3fe08f}"
            + "h1{margin:0;font-size:21px;font-weight:700;letter-spacing:-.02em}"
            + ".sub{font-size:12px;color:var(--mut);margin-top:1px}"
            + ".pill{background:var(--card);border:1px solid var(--border);color:var(--txt);padding:7px 11px;border-radius:999px;font-size:12px;font-weight:600}"
            + ".tabs{display:grid;grid-template-columns:repeat(5,1fr);gap:5px;background:rgba(255,255,255,.06);padding:5px;border-radius:16px;border:1px solid var(--border);margin-bottom:16px}"
            + ".tab{border:0;background:transparent;color:var(--mut);padding:10px 4px;border-radius:12px;font-size:13px;font-weight:600;cursor:pointer;transition:.15s}"
            + ".tab.on{background:#f4f7fb;color:#080e1c;box-shadow:0 4px 14px rgba(0,0,0,.3)}"
            + ".card{background:var(--card);border:1px solid var(--border);border-radius:22px;padding:18px;backdrop-filter:blur(18px);-webkit-backdrop-filter:blur(18px)}"
            + ".hide{display:none}"
            + "label{display:block;font-size:12px;color:var(--mut);margin:0 0 7px;font-weight:600;letter-spacing:.03em;text-transform:uppercase}"
            + "input,textarea{width:100%;background:rgba(0,0,0,.32);border:1px solid var(--border);color:var(--txt);border-radius:14px;padding:13px 14px;font-size:16px;font-family:inherit;outline:none;margin-bottom:14px}"
            + "input:focus,textarea:focus{border-color:var(--acc)}"
            + "textarea{resize:none;min-height:92px}"
            + ".moods{display:flex;gap:8px;margin-bottom:16px;flex-wrap:wrap}"
            + ".mood{border:1px solid var(--border);background:rgba(255,255,255,.06);color:var(--txt);border-radius:999px;padding:7px 12px;font-size:12px;font-weight:600;display:flex;align-items:center;gap:7px;cursor:pointer}"
            + ".mood.on{border-color:#fff;background:rgba(255,255,255,.18)}"
            + ".sw{width:11px;height:11px;border-radius:50%}"
            + ".btn{width:100%;border:0;border-radius:14px;padding:14px;font-size:15px;font-weight:700;background:#f4f7fb;color:#080e1c;cursor:pointer;transition:transform .08s,opacity .15s}"
            + ".btn:active{transform:scale(.98)}"
            + ".btn:disabled{opacity:.5}"
            + ".filebox{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:8px;border:1.5px dashed rgba(255,255,255,.28);border-radius:16px;padding:24px 12px;margin-bottom:14px;cursor:pointer;background:rgba(0,0,0,.2);text-align:center}"
            + ".filebox img{max-width:100%;max-height:190px;border-radius:12px;display:block}"
            + ".chips{display:grid;grid-template-columns:repeat(3,1fr);gap:8px;margin-bottom:14px}"
            + ".chip{border:1px solid var(--border);background:rgba(255,255,255,.07);color:var(--txt);padding:11px 6px;border-radius:12px;font-size:14px;font-weight:600;cursor:pointer}"
            + ".chip.on{background:var(--acc);border-color:var(--acc);color:#06101f}"
            + ".bar{display:grid;grid-template-columns:repeat(4,1fr);gap:8px;margin-top:14px}"
            + ".act{background:rgba(255,255,255,.07);border:1px solid var(--border);color:var(--txt);border-radius:14px;padding:11px 4px;font-size:12px;font-weight:600;cursor:pointer}"
            + ".pin{margin-bottom:14px}"
            + ".toast{position:fixed;left:50%;bottom:22px;transform:translateX(-50%) translateY(90px);background:#f4f7fb;color:#080e1c;padding:11px 18px;border-radius:999px;font-size:13px;font-weight:700;box-shadow:0 10px 30px rgba(0,0,0,.45);transition:.25s;z-index:9;white-space:nowrap;max-width:92vw;overflow:hidden;text-overflow:ellipsis}"
            + ".toast.on{transform:translateX(-50%) translateY(0)}"
            + ".toast.err{background:#ff5d5d;color:#fff}"
            + "</style></head><body><div class='wrap'>"
            + "<div class='hdr'><div class='brand'><span class='dot'></span><div><h1>TV Drop</h1><div class='sub'>Local Wi-Fi · Zero Cloud</div></div></div>"
            + "<div class='pill' id='pinPill'>PIN ••••</div></div>"
            + "<div id='pinCard' class='card pin hide'><label>Session PIN (shown on TV)</label>"
            + "<input id='pinIn' maxlength='4' autocapitalize='characters' placeholder='e.g. A7K2'/>"
            + "<button class='btn' onclick='savePin()'>Connect</button></div>"
            + "<div class='tabs'>"
            + "<button class='tab on' onclick='tab(\"note\",this)'>Note</button>"
            + "<button class='tab' onclick='tab(\"photo\",this)'>Photo</button>"
            + "<button class='tab' onclick='tab(\"timer\",this)'>Timer</button>"
            + "<button class='tab' onclick='tab(\"link\",this)'>Link</button>"
            + "<button class='tab' onclick='tab(\"bot\",this);loadOwner()'>Setup</button>"
            + "</div>"
            + "<div id='p-note' class='card'>"
            + "<label>Big Headline</label>"
            + "<textarea id='nTitle' maxlength='160' placeholder='Dinner is ready!'></textarea>"
            + "<label>Subtitle (optional)</label>"
            + "<input id='nSub' maxlength='220' placeholder='Come to the kitchen'/>"
            + "<label>Mood</label><div class='moods' id='moodRow'></div>"
            + "<label>Auto-clear after (optional)</label>"
            + "<input id='nExp' type='number' min='0' max='720' placeholder='0 = stay on screen (minutes)'/>"
            + "<button class='btn' onclick='sendNote()'>Beam Note to TV</button>"
            + "</div>"
            + "<div id='p-photo' class='card hide'>"
            + "<input id='fIn' type='file' accept='image/*' class='hide' onchange='pickFile(this)'/>"
            + "<div class='filebox' onclick='document.getElementById(\"fIn\").click()'>"
            + "<div id='fPreview' style='color:var(--mut);font-size:14px'>Tap to choose a photo or take one</div></div>"
            + "<label>Caption (optional)</label>"
            + "<input id='fCap' maxlength='140' placeholder='Weekend memory'/>"
            + "<button class='btn' id='photoBtn' onclick='sendPhoto()'>Beam Photo to TV</button>"
            + "</div>"
            + "<div id='p-timer' class='card hide'>"
            + "<label>Quick Presets</label>"
            + "<div class='chips'>"
            + "<button class='chip' onclick='pickMin(5,this)'>5 min</button>"
            + "<button class='chip on' onclick='pickMin(10,this)'>10 min</button>"
            + "<button class='chip' onclick='pickMin(15,this)'>15 min</button>"
            + "<button class='chip' onclick='pickMin(30,this)'>30 min</button>"
            + "<button class='chip' onclick='pickMin(45,this)'>45 min</button>"
            + "<button class='chip' onclick='pickMin(60,this)'>60 min</button>"
            + "</div>"
            + "<label>Or Custom Minutes</label>"
            + "<input id='tMin' type='number' min='1' max='720' value='10'/>"
            + "<label>Label</label>"
            + "<input id='tLab' maxlength='60' placeholder='Match starts / Tea ready'/>"
            + "<button class='btn' onclick='sendTimer()'>Start Timer on TV</button>"
            + "</div>"
            + "<div id='p-link' class='card hide'>"
            + "<label>YouTube or Web Link</label>"
            + "<input id='lUrl' type='url' placeholder='https://youtube.com/watch?v=...'/>"
            + "<button class='btn' onclick='sendLink(false)'>Open Now on TV</button>"
            + "<button class='btn' style='margin-top:10px;background:rgba(255,255,255,.14);color:#f4f7fb;border:1px solid var(--border)' onclick='sendLink(true)'>Add to Party DJ Queue</button>"
            + "</div>"
            + "<div id='p-bot' class='card hide'>"
            + "<label>Telegram Owner Bot (No Reinstall!)</label>"
            + "<div id='botCur' style='color:var(--mut);font-size:13px;margin-bottom:12px'>Loading…</div>"
            + "<input id='bTok' placeholder='New BotFather Token'/>"
            + "<input id='bId' inputmode='numeric' placeholder='Numeric Owner User ID'/>"
            + "<button class='btn' onclick='saveBot()'>Save & Restart Bot</button>"
            + "<button class='btn' style='margin-top:8px;background:rgba(255,93,93,.22);color:#ffb0b0;border:1px solid rgba(255,93,93,.35)' onclick='clearBot()'>Disconnect Bot</button>"
            + "<hr style='border:0;border-top:1px solid var(--border);margin:18px 0'/>"
            + "<label>TV Private DNS</label>"
            + "<div id='dnsCur' style='color:var(--mut);font-size:13px;margin-bottom:10px'>Loading…</div>"
            + "<div class='chips'>"
            + "<button class='chip' onclick='setDns(\"hostname\",\"dns.adguard-dns.com\")'>AdGuard</button>"
            + "<button class='chip' onclick='setDns(\"hostname\",\"1dot1dot1dot1.cloudflare-dns.com\")'>Cloudflare</button>"
            + "<button class='chip' onclick='setDns(\"hostname\",\"dns.quad9.net\")'>Quad9</button>"
            + "</div>"
            + "<input id='dHost' placeholder='Custom DNS host (e.g. xxxx.dns.nextdns.io)'/>"
            + "<button class='btn' onclick='setDns(\"hostname\",document.getElementById(\"dHost\").value.trim())'>Set Custom DNS</button>"
            + "<button class='btn' style='margin-top:8px;background:rgba(255,255,255,.12);color:#f4f7fb;border:1px solid var(--border)' onclick='setDns(\"opportunistic\",\"\")'>Reset to Automatic</button>"
            + "<button class='btn' style='margin-top:8px;background:rgba(255,93,93,.22);color:#ffb0b0;border:1px solid rgba(255,93,93,.35)' onclick='setDns(\"off\",\"\")'>Delete / Turn Off DNS</button>"
            + "</div>"
            + "<div class='bar'>"
            + "<button class='act' onclick='act(\"prev\")'>← Prev</button>"
            + "<button class='act' onclick='act(\"next\")'>Next →</button>"
            + "<button class='act' onclick='act(\"toggle_qr\")'>QR</button>"
            + "<button class='act' onclick='act(\"clear\")'>Clear</button>"
            + "</div>"
            + "</div><div class='toast' id='toast'></div>"
            + "<script>"
            + "const MOODS=[['Midnight','#2858b8'],['Aurora','#0d7c72'],['Sunset','#b83a5e'],['Ember','#b5411f'],['Obsidian','#525866']];"
            + "let mood=0,file=null;"
            + "const qs=new URLSearchParams(location.search);"
            + "let tok=(qs.get('t')||localStorage.getItem('tvdrop_tok')||'').toUpperCase();"
            + "if(qs.get('t'))localStorage.setItem('tvdrop_tok',tok);"
            + "function syncPin(){document.getElementById('pinPill').textContent=tok?('PIN '+tok):'NO PIN';document.getElementById('pinCard').classList.toggle('hide',!!tok);}"
            + "syncPin();"
            + "function savePin(){const v=document.getElementById('pinIn').value.trim().toUpperCase();if(v.length===4){tok=v;localStorage.setItem('tvdrop_tok',tok);syncPin();toast('PIN saved');}}"
            + "const mr=document.getElementById('moodRow');"
            + "MOODS.forEach((m,i)=>{const b=document.createElement('button');b.className='mood'+(i===0?' on':'');b.innerHTML='<span class=\"sw\" style=\"background:'+m[1]+'\"></span>'+m[0];b.onclick=()=>{mood=i;document.querySelectorAll('.mood').forEach((x,j)=>x.classList.toggle('on',j===i));};mr.appendChild(b);});"
            + "function tab(n,el){document.querySelectorAll('.tab').forEach(b=>b.classList.remove('on'));el.classList.add('on');['note','photo','timer','link','bot'].forEach(k=>document.getElementById('p-'+k).classList.toggle('hide',k!==n));}"
            + "function pickMin(m,el){document.getElementById('tMin').value=m;document.querySelectorAll('.chip').forEach(c=>c.classList.remove('on'));el.classList.add('on');}"
            + "let tt;function toast(msg,err){const el=document.getElementById('toast');el.textContent=msg;el.className='toast on'+(err?' err':'');clearTimeout(tt);tt=setTimeout(()=>el.className='toast',2400);}"
            + "async function api(p,body){const r=await fetch(p,{method:'POST',headers:{'Content-Type':'application/json','X-Drop-Token':tok},body:JSON.stringify(body)});const d=await r.json();if(!d.ok){if(r.status===403){tok='';syncPin();}toast(d.error||'Failed',1);}else toast(d.message||'Sent');return d;}"
            + "function sendNote(){const title=document.getElementById('nTitle').value.trim(),subtitle=document.getElementById('nSub').value.trim(),expireMinutes=parseInt(document.getElementById('nExp').value||'0',10);if(!title&&!subtitle)return toast('Type a message first',1);api('/api/note',{title,subtitle,mood,expireMinutes});}"
            + "function sendTimer(){const minutes=parseInt(document.getElementById('tMin').value||'0',10),label=document.getElementById('tLab').value.trim()||'Timer';api('/api/timer',{minutes,label,mood});}"
            + "function sendLink(queue){const url=document.getElementById('lUrl').value.trim();if(!url)return toast('Paste a link first',1);api('/api/link',{url,queue});}"
            + "function act(action){api('/api/action',{action});}"
            + "async function loadOwner(){try{const r=await fetch('/api/owner',{headers:{'X-Drop-Token':tok}});const d=await r.json();if(!d.ok)return;document.getElementById('botCur').textContent=d.configured?('Active: '+d.maskedToken+' · Owner '+d.ownerId+' ('+d.state+')'):'Not configured';document.getElementById('dnsCur').textContent='Current: '+d.dnsMode+(d.dnsHost?(' · '+d.dnsHost):'');if(d.ownerId)document.getElementById('bId').value=d.ownerId;}catch(e){}}"
            + "async function saveBot(){const token=document.getElementById('bTok').value.trim(),ownerId=document.getElementById('bId').value.trim();await api('/api/owner',{token,ownerId});setTimeout(loadOwner,1200);}"
            + "async function clearBot(){await api('/api/owner',{clear:true});setTimeout(loadOwner,800);}"
            + "async function setDns(mode,specifier){await api('/api/dns',{mode,specifier});setTimeout(loadOwner,500);}"
            + "function pickFile(inp){file=inp.files&&inp.files[0];if(!file)return;const url=URL.createObjectURL(file);document.getElementById('fPreview').innerHTML='<img src=\"'+url+'\"/><div style=\"margin-top:6px;color:#9aa6be;font-size:12px\">'+file.name+'</div>';}"
            + "function resizeJpeg(f){return new Promise((res,rej)=>{const img=new Image(),u=URL.createObjectURL(f);img.onload=()=>{URL.revokeObjectURL(u);let w=img.width,h=img.height,max=1920;if(w>max||h>max){const s=Math.min(max/w,max/h);w=Math.round(w*s);h=Math.round(h*s);}const c=document.createElement('canvas');c.width=w;c.height=h;c.getContext('2d').drawImage(img,0,0,w,h);c.toBlob(b=>b?res(b):rej(new Error('encode')),'image/jpeg',0.88);};img.onerror=()=>rej(new Error('load'));img.src=u;});}"
            + "async function sendPhoto(){if(!file)return toast('Choose a photo first',1);const btn=document.getElementById('photoBtn');btn.disabled=true;btn.textContent='Beaming...';try{const blob=await resizeJpeg(file);const cap=encodeURIComponent(document.getElementById('fCap').value.trim());const r=await fetch('/api/photo',{method:'POST',headers:{'Content-Type':'image/jpeg','X-Drop-Token':tok,'X-Drop-Caption':cap,'X-Drop-Mood':String(mood)},body:blob});const d=await r.json();if(!d.ok){if(r.status===403){tok='';syncPin();}toast(d.error||'Upload failed',1);}else toast(d.message||'Photo beamed!');}catch(e){toast('Could not read photo',1);}btn.disabled=false;btn.textContent='Beam Photo to TV';}"
            + "</script></body></html>";
}
