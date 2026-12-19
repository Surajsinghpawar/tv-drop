package com.suraj.tvdrop;

import org.junit.Test;
import static org.junit.Assert.*;

public class QrTest {
    @Test
    public void encodesLocalDropUrl() {
        boolean[][] m = Qr.encode("http://192.168.1.3:8080/?t=A7K2");
        assertNotNull(m);
        assertEquals(m.length, m[0].length);
        assertTrue(m.length >= 25); // version 2+
        // Top-left finder corners must be dark
        assertTrue(m[0][0]);
        assertTrue(m[6][6]);
        assertTrue(m[3][3]);
        // Bottom-left dark module at (8, size - 8)
        assertTrue(m[m.length - 8][8]);
    }

    @Test
    public void moodLookupAndClamp() {
        assertEquals(0, DropItem.clampMood(-1));
        assertEquals(0, DropItem.clampMood(99));
        assertEquals(1, DropItem.moodByName("aurora"));
        assertEquals(-1, DropItem.moodByName("unknown"));
    }

    @Test
    public void buildsGuestWifiQrPayload() {
        DropItem item = DropItem.wifi("MyHome:5G", "pass;word", 0);
        assertEquals(DropItem.Type.WIFI, item.type);
        assertEquals("WIFI:T:WPA;S:MyHome\\:5G;P:pass\\;word;;", item.wifiPayload);
        assertNotNull(Qr.encode(item.wifiPayload));
    }
}
