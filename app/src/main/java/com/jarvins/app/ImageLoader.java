package com.jarvins.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.widget.ImageView;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Carrega imagens da internet em segundo plano, com cache em memória (sem bibliotecas externas). */
final class ImageLoader {
    private ImageLoader() {}

    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<String, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 8)) {
                @Override protected int sizeOf(String k, Bitmap b) {
                    return b.getByteCount();
                }
            };
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);

    static void load(final ImageView iv, final String url, final int maxPx) {
        iv.setTag(url);
        Bitmap hit = CACHE.get(url);
        if (hit != null) {
            iv.setImageBitmap(hit);
            return;
        }
        iv.setImageDrawable(null);
        POOL.execute(new Runnable() {
            @Override public void run() {
                try {
                    byte[] data = download(url);
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    int sample = 1;
                    while (o.outWidth / (sample * 2) >= maxPx && o.outHeight / (sample * 2) >= maxPx) sample *= 2;
                    o = new BitmapFactory.Options();
                    o.inSampleSize = sample;
                    final Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    if (b == null) return;
                    CACHE.put(url, b);
                    iv.post(new Runnable() {
                        @Override public void run() {
                            if (url.equals(iv.getTag())) iv.setImageBitmap(b);
                        }
                    });
                } catch (Throwable ignored) { }
            }
        });
    }

    private static byte[] download(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
            if (c.getResponseCode() >= 400) throw new java.io.IOException("HTTP " + c.getResponseCode());
            byte[] d = Net.readAll(c.getInputStream());
            if (d.length > 6 * 1024 * 1024) throw new java.io.IOException("grande demais");
            return d;
        } finally {
            c.disconnect();
        }
    }
}
