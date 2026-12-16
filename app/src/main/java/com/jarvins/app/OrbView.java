package com.jarvins.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/** A bolha da IA: anéis azuis que ondulam com a voz, no estilo do J.A.R.V.I.S do vídeo. */
public class OrbView extends View {
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint title = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grid = new Paint();
    private final Path path = new Path();
    private final float[] phase = {0f, 1.3f, 2.1f, 3.4f, 4.2f, 5.1f};
    private float t = 0f;
    private float sm = 0f;
    private long last = 0L;

    public OrbView(Context c) {
        super(c);
        init();
    }

    public OrbView(Context c, AttributeSet a) {
        super(c, a);
        init();
    }

    private void init() {
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeCap(Paint.Cap.ROUND);
        grid.setColor(0x163EA0FF);
        grid.setStrokeWidth(1f);
        label.setColor(0xFF7FDBFF);
        label.setTextAlign(Paint.Align.CENTER);
        label.setLetterSpacing(0.35f);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setColor(0x99B8F3FF);
        title.setTextAlign(Paint.Align.CENTER);
        title.setLetterSpacing(0.5f);
        title.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
    }

    @Override
    protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        float dt = last == 0 ? 0.016f : Math.min(0.05f, (now - last) / 1000f);
        last = now;

        int st = Hub.state;
        float target;
        float speed;
        String name;
        switch (st) {
            case Hub.SPEAKING:
                target = Hub.level; speed = 1.6f; name = "FALANDO"; break;
            case Hub.LISTENING:
                target = Math.max(0.15f, Hub.level); speed = 1.2f; name = "OUVINDO"; break;
            case Hub.THINKING:
                target = 0.3f; speed = 3.0f; name = "PENSANDO"; break;
            default:
                target = 0.06f + 0.04f * (float) Math.sin(t * 1.5f); speed = 0.5f; name = "EM ESPERA";
        }
        sm += (target - sm) * Math.min(1f, dt * 10f);
        t += dt * speed;

        int w = getWidth();
        int h = getHeight();
        c.drawColor(0xFF040A1A);
        for (float x = 0; x < w; x += 56f) c.drawLine(x, 0, x, h, grid);
        for (float y = 0; y < h; y += 56f) c.drawLine(0, y, w, y, grid);

        float cx = w / 2f;
        float cy = h * 0.30f;
        float r = Math.min(w, h) * 0.24f;

        halo.setShader(new RadialGradient(cx, cy, r * 1.8f,
                new int[]{0x552FB8FF, 0x222F6BFF, 0x00040A1A}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r * 1.8f, halo);

        for (int i = 0; i < 6; i++) {
            float baseR = r * (0.70f + 0.075f * i);
            float amp = r * 0.035f * (1f + i * 0.3f) * (0.4f + sm * 3f);
            int lobes = 3 + i;
            path.reset();
            int steps = 110;
            for (int s = 0; s <= steps; s++) {
                float a = (float) (2.0 * Math.PI * s / steps);
                float rr = baseR
                        + amp * (float) Math.sin(lobes * a + t * (1.2f + 0.35f * i) + phase[i])
                        + amp * 0.5f * (float) Math.sin((lobes + 2) * a - t * (0.8f + 0.2f * i));
                float x = cx + rr * (float) Math.cos(a);
                float y = cy + rr * (float) Math.sin(a);
                if (s == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            path.close();
            int blue = 255 - i * 8;
            int green = 200 - i * 14;
            ring.setStrokeWidth(10f);
            ring.setColor(((40 + (int) (sm * 80)) << 24) | (30 << 16) | (green << 8) | blue);
            c.drawPath(path, ring);
            ring.setStrokeWidth(2.6f - i * 0.2f);
            ring.setColor(((190 - i * 15) << 24) | (60 << 16) | (green << 8) | blue);
            c.drawPath(path, ring);
        }

        float coreR = r * 0.32f * (1f + sm * 0.35f);
        core.setShader(new RadialGradient(cx, cy, coreR,
                new int[]{0xFFD9F8FF, 0xFF2FB8FF, 0x00103A6B}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, coreR, core);

        label.setTextSize(Math.min(w, h) * 0.034f);
        c.drawText(name, cx, cy + r * 1.55f, label);
        title.setTextSize(Math.min(w, h) * 0.04f);
        c.drawText("J.A.R.V.I.N.S", cx, h * 0.09f, title);

        postInvalidateOnAnimation();
    }
}
