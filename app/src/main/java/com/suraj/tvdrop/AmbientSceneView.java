package com.suraj.tvdrop;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Random;

/**
 * Lightweight GPU-drawn animated ambient scenes (rain, fireplace embers, aurora waves, breathing clock).
 * Zero video files, zero network, silky smooth on 2 GB RAM TVs.
 */
final class AmbientSceneView extends View {
    static final String[] SCENES = { "rain", "embers", "aurora", "clock" };

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final SimpleDateFormat clockFmt = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private final SimpleDateFormat dateFmt = new SimpleDateFormat("EEEE, d MMMM", Locale.getDefault());

    private String scene = "aurora";
    private float time = 0f;
    private boolean running = false;

    private final float[] px = new float[55];
    private final float[] py = new float[55];
    private final float[] pv = new float[55];
    private final float[] ps = new float[55];

    private final Runnable frame = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            time += 0.035f;
            stepParticles();
            invalidate();
            postDelayed(this, 33); // ~30 fps, very light CPU/GPU load
        }
    };

    AmbientSceneView(Context context) {
        super(context);
        Random r = new Random(42);
        for (int i = 0; i < px.length; i++) {
            px[i] = r.nextFloat();
            py[i] = r.nextFloat();
            pv[i] = 0.008f + r.nextFloat() * 0.018f;
            ps[i] = 1.5f + r.nextFloat() * 3.5f;
        }
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    void setScene(String name) {
        String s = name == null ? "aurora" : name.trim().toLowerCase(Locale.US);
        boolean valid = false;
        for (String ok : SCENES) if (ok.equals(s)) valid = true;
        this.scene = valid ? s : "aurora";
        invalidate();
    }

    String getScene() {
        return scene;
    }

    void start() {
        if (running) return;
        running = true;
        removeCallbacks(frame);
        post(frame);
    }

    void stop() {
        running = false;
        removeCallbacks(frame);
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    private void stepParticles() {
        if ("rain".equals(scene)) {
            for (int i = 0; i < px.length; i++) {
                py[i] += pv[i] * 2.2f;
                px[i] -= pv[i] * 0.35f;
                if (py[i] > 1.05f || px[i] < -0.05f) {
                    py[i] = -0.05f;
                    px[i] = (px[i] + 1.25f) % 1.1f;
                }
            }
        } else if ("embers".equals(scene)) {
            for (int i = 0; i < px.length; i++) {
                py[i] -= pv[i] * 0.48f;
                px[i] += (float) Math.sin(time * 1.4f + i) * 0.0016f;
                if (py[i] < -0.05f) {
                    py[i] = 1.05f;
                    px[i] = (i * 0.173f + (time * 0.03f)) % 1.0f;
                }
            }
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        switch (scene) {
            case "rain":
                drawRain(canvas, w, h);
                break;
            case "embers":
                drawEmbers(canvas, w, h);
                break;
            case "clock":
                drawBreathingClock(canvas, w, h);
                break;
            default:
                drawAurora(canvas, w, h);
                break;
        }
        drawClockOverlay(canvas, w, h, "clock".equals(scene));
    }

    private void drawRain(Canvas canvas, int w, int h) {
        canvas.drawColor(0xFF060A14);
        paint.setShader(new RadialGradient(w * 0.25f, h * 0.1f, Math.max(w, h) * 0.7f,
                0x401D4E89, 0x00000000, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);

        paint.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < px.length; i++) {
            float x = px[i] * w;
            float y = py[i] * h;
            float len = 18f + ps[i] * 11f;
            int alpha = Math.min(180, (int) (45 + ps[i] * 28));
            paint.setColor((alpha << 24) | 0xA8D5FF);
            paint.setStrokeWidth(Math.max(1f, ps[i] * 0.45f));
            canvas.drawLine(x, y, x - len * 0.18f, y + len, paint);
        }
    }

    private void drawEmbers(Canvas canvas, int w, int h) {
        canvas.drawColor(0xFF0D0503);
        float pulse = 0.85f + 0.15f * (float) Math.sin(time * 2.2f);
        paint.setShader(new LinearGradient(0, h, 0, h * 0.2f,
                0xB09E2A0B, 0x00000000, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(new RadialGradient(w * 0.5f, h * 1.05f, Math.max(w, h) * 0.55f * pulse,
                0xAAFF6A1A, 0x00000000, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);

        for (int i = 0; i < px.length; i++) {
            float x = px[i] * w;
            float y = py[i] * h;
            int alpha = (int) (Math.max(0f, Math.min(1f, py[i])) * 210f);
            int color = (i % 3 == 0) ? 0xFFD27D : 0xFF6B2B;
            paint.setColor((alpha << 24) | color);
            canvas.drawCircle(x, y, ps[i] * 1.35f, paint);
        }
    }

    private void drawAurora(Canvas canvas, int w, int h) {
        canvas.drawColor(0xFF040914);
        float sx1 = w * (0.25f + 0.18f * (float) Math.sin(time * 0.35f));
        float sy1 = h * (0.25f + 0.10f * (float) Math.cos(time * 0.27f));
        paint.setShader(new RadialGradient(sx1, sy1, Math.max(w, h) * 0.62f,
                0x7014B8A6, 0x00000000, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);

        float sx2 = w * (0.72f + 0.15f * (float) Math.cos(time * 0.29f));
        float sy2 = h * (0.68f + 0.14f * (float) Math.sin(time * 0.22f));
        paint.setShader(new RadialGradient(sx2, sy2, Math.max(w, h) * 0.58f,
                0x666D28D9, 0x00000000, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);

        float sx3 = w * (0.50f + 0.22f * (float) Math.sin(time * 0.19f + 1.5f));
        float sy3 = h * 0.35f;
        paint.setShader(new RadialGradient(sx3, sy3, Math.max(w, h) * 0.45f,
                0x443B82F6, 0x00000000, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
    }

    private void drawBreathingClock(Canvas canvas, int w, int h) {
        canvas.drawColor(0xFF040508);
        float breath = 0.78f + 0.22f * (float) Math.sin(time * 0.7f);
        paint.setShader(new RadialGradient(w * 0.5f, h * 0.5f, Math.max(w, h) * 0.48f * breath,
                0x502563EB, 0x00000000, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
    }

    private void drawClockOverlay(Canvas canvas, int w, int h, boolean hero) {
        Date now = new Date();
        String t = clockFmt.format(now);
        String d = dateFmt.format(now).toUpperCase(Locale.getDefault());
        float density = getResources().getDisplayMetrics().density;

        if (hero) {
            textPaint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            textPaint.setTextSize(136f * density);
            textPaint.setColor(0xF5FFFFFF);
            canvas.drawText(t, w / 2f, h * 0.54f, textPaint);

            textPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            textPaint.setTextSize(18f * density);
            textPaint.setColor(0x99FFFFFF);
            textPaint.setLetterSpacing(0.14f);
            canvas.drawText(d, w / 2f, h * 0.54f + 46f * density, textPaint);
            textPaint.setLetterSpacing(0f);
        } else {
            textPaint.setTextAlign(Paint.Align.RIGHT);
            textPaint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            textPaint.setTextSize(54f * density);
            textPaint.setColor(0xDDFFFFFF);
            canvas.drawText(t, w - 48f * density, 84f * density, textPaint);

            textPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            textPaint.setTextSize(13f * density);
            textPaint.setColor(0x88FFFFFF);
            textPaint.setLetterSpacing(0.10f);
            canvas.drawText(scene.toUpperCase(Locale.US) + "  ·  " + d, w - 48f * density, 112f * density, textPaint);
            textPaint.setLetterSpacing(0f);
            textPaint.setTextAlign(Paint.Align.CENTER);
        }
    }
}
