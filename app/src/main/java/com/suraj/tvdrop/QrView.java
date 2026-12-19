package com.suraj.tvdrop;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewOutlineProvider;

/**
 * Crisp high-contrast rounded QR code view with a 4-module quiet zone so any phone camera
 * can scan it immediately from across the living room.
 */
final class QrView extends View {
    private static final int QUIET = 4;
    private static final int LIGHT = 0xFFF4F6FA;
    private static final int DARK = 0xFF0A1020;

    private final Paint paint = new Paint();
    private boolean[][] modules;

    QrView(Context context, float cornerDp) {
        super(context);
        paint.setColor(DARK);
        paint.setAntiAlias(false);
        float radius = cornerDp * context.getResources().getDisplayMetrics().density;
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        setClipToOutline(true);
    }

    boolean setText(String text) {
        modules = (text == null || text.isEmpty()) ? null : Qr.encode(text);
        invalidate();
        return modules != null;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(LIGHT);
        if (modules == null) return;
        int n = modules.length + 2 * QUIET;
        int side = Math.min(getWidth(), getHeight());
        int scale = Math.max(1, side / n);
        int left = (getWidth() - scale * n) / 2 + QUIET * scale;
        int top = (getHeight() - scale * n) / 2 + QUIET * scale;
        for (int y = 0; y < modules.length; y++) {
            for (int x = 0; x < modules.length; x++) {
                if (modules[y][x]) {
                    canvas.drawRect(
                            left + x * scale,
                            top + y * scale,
                            left + (x + 1) * scale,
                            top + (y + 1) * scale,
                            paint
                    );
                }
            }
        }
    }
}
