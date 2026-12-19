package com.suraj.tvdrop;

import android.content.Context;
import android.provider.Settings;

/**
 * Reads, updates, resets, or turns off Android Private DNS via Settings.Global
 * (requires WRITE_SECURE_SETTINGS granted via ADB).
 */
final class DnsHelper {
    static final String ADGUARD = "dns.adguard-dns.com";
    static final String CLOUDFLARE = "1dot1dot1dot1.cloudflare-dns.com";
    static final String QUAD9 = "dns.quad9.net";

    private DnsHelper() {}

    static String getMode(Context ctx) {
        try {
            String m = Settings.Global.getString(ctx.getContentResolver(), "private_dns_mode");
            return (m == null || m.trim().isEmpty()) ? "opportunistic" : m.trim();
        } catch (Exception e) {
            return "unknown";
        }
    }

    static String getSpecifier(Context ctx) {
        try {
            String s = Settings.Global.getString(ctx.getContentResolver(), "private_dns_specifier");
            return s == null ? "" : s.trim();
        } catch (Exception e) {
            return "";
        }
    }

    static String formatStatus(Context ctx) {
        String mode = getMode(ctx);
        String spec = getSpecifier(ctx);
        if ("hostname".equals(mode) && !spec.isEmpty()) {
            return "Private DNS: Custom (" + spec + ")";
        }
        if ("off".equals(mode)) {
            return "Private DNS: OFF (disabled)";
        }
        return "Private DNS: Automatic (opportunistic)" + (spec.isEmpty() ? "" : ("\nSaved host: " + spec));
    }

    static boolean setHostname(Context ctx, String host) {
        try {
            String clean = host.trim();
            Settings.Global.putString(ctx.getContentResolver(), "private_dns_specifier", clean);
            Settings.Global.putString(ctx.getContentResolver(), "private_dns_mode", "hostname");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean resetAuto(Context ctx) {
        try {
            Settings.Global.putString(ctx.getContentResolver(), "private_dns_specifier", "");
            Settings.Global.putString(ctx.getContentResolver(), "private_dns_mode", "opportunistic");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean turnOff(Context ctx) {
        try {
            Settings.Global.putString(ctx.getContentResolver(), "private_dns_specifier", "");
            Settings.Global.putString(ctx.getContentResolver(), "private_dns_mode", "off");
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
