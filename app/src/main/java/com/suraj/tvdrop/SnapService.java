package com.suraj.tvdrop;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.Executors;

/**
 * Screenshot-only accessibility service (Android 11+) for the owner's /snap Telegram command.
 * Does NOT request key filtering or read any UI events, so remote key repeat is unaffected.
 */
public final class SnapService extends AccessibilityService {
    interface Callback {
        void onCaptured(File jpegFile);
        void onFailed(String reason);
    }

    private static volatile SnapService instance;

    static boolean isConnected() {
        return instance != null;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Unused — this service only handles explicit owner /snap requests.
    }

    @Override
    public void onInterrupt() {
        // Nothing to interrupt.
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    static void capture(File outFile, Callback cb) {
        SnapService svc = instance;
        if (svc == null) {
            cb.onFailed("Screenshot service is not enabled on the TV.");
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            cb.onFailed("Screenshot capture requires Android 11+.");
            return;
        }
        try {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, Executors.newSingleThreadExecutor(),
                    new TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(ScreenshotResult result) {
                            HardwareBuffer hb = null;
                            Bitmap hw = null;
                            Bitmap soft = null;
                            try {
                                hb = result.getHardwareBuffer();
                                hw = Bitmap.wrapHardwareBuffer(hb, result.getColorSpace());
                                if (hw == null) {
                                    cb.onFailed("Could not read screenshot buffer.");
                                    return;
                                }
                                soft = hw.copy(Bitmap.Config.ARGB_8888, false);
                                if (soft == null) {
                                    cb.onFailed("Could not copy screenshot bitmap.");
                                    return;
                                }
                                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                                    soft.compress(Bitmap.CompressFormat.JPEG, 82, fos);
                                    fos.flush();
                                }
                                cb.onCaptured(outFile);
                            } catch (Exception e) {
                                cb.onFailed("Failed to encode screenshot: " + e.getMessage());
                            } finally {
                                if (soft != null) soft.recycle();
                                if (hw != null) hw.recycle();
                                if (hb != null) hb.close();
                            }
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            if (errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) {
                                cb.onFailed("Blocked by DRM / protected content (e.g. Netflix or Prime Video).");
                            } else {
                                cb.onFailed("Screenshot failed (error " + errorCode + ").");
                            }
                        }
                    });
        } catch (Exception e) {
            cb.onFailed("Screenshot exception: " + e.getMessage());
        }
    }
}
