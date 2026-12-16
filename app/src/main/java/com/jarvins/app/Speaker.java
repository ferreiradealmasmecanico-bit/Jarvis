package com.jarvins.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.audiofx.Visualizer;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Voz da IA. Se houver chave + ID de voz do ElevenLabs (a voz do áudio "Jarvis (UCM)") e internet, usa essa voz.
 * Senão, usa a voz em português do próprio Android. Enquanto fala, alimenta a bolha (Hub.level).
 */
final class Speaker {
    private static Speaker inst;

    static synchronized Speaker get(Context c) {
        if (inst == null) inst = new Speaker(c.getApplicationContext());
        return inst;
    }

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Random rnd = new Random();
    private TextToSpeech tts;
    private volatile boolean ttsReady = false;
    private volatile CountDownLatch utter;
    private volatile boolean speaking = false;
    private volatile boolean vizOk = false;
    private MediaPlayer mp;
    private Visualizer viz;

    private Speaker(Context c) {
        ctx = c;
    }

    private static final class Item {
        String text;
        Future<File> file;
    }

    private final LinkedBlockingQueue<Item> queue = new LinkedBlockingQueue<>();
    private final ExecutorService fetchPool = Executors.newFixedThreadPool(2);
    private final Object idle = new Object();
    private int pending = 0;
    private Thread worker;

    /** Fala o texto e só retorna quando termina (chame fora da thread principal). */
    void speak(String text) {
        enqueue(text);
        waitIdle();
    }

    /**
     * Põe uma frase na fila de fala. A voz da próxima frase já é baixada enquanto a anterior toca,
     * então respostas longas (ou transmitidas aos poucos pela IA) começam a falar quase de imediato.
     */
    void enqueue(String text) {
        final String clean = Text.forSpeech(text, 700);
        if (clean.isEmpty()) return;
        Item it = new Item();
        it.text = clean;
        final String key = Prefs.str(ctx, "eleven_key", "").trim();
        final String voice = Prefs.str(ctx, "eleven_voice", "").trim();
        if (!key.isEmpty() && !voice.isEmpty()) {
            final String model = Prefs.str(ctx, "eleven_model", "eleven_flash_v2_5").trim();
            it.file = fetchPool.submit(new Callable<File>() {
                @Override public File call() throws Exception {
                    File f = File.createTempFile("tts", ".mp3", ctx.getCacheDir());
                    FileOutputStream fo = new FileOutputStream(f);
                    try {
                        fo.write(eleven(clean, key, voice, model));
                    } finally {
                        fo.close();
                    }
                    return f;
                }
            });
        }
        boolean begin;
        synchronized (idle) {
            begin = pending == 0;
            pending++;
        }
        if (begin) beginSpeaking();
        ensureWorker();
        queue.add(it);
    }

    /** Espera a fila de fala esvaziar. */
    void waitIdle() {
        long end = System.currentTimeMillis() + 180000;
        synchronized (idle) {
            while (pending > 0 && System.currentTimeMillis() < end) {
                try {
                    idle.wait(500);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    private synchronized void ensureWorker() {
        if (worker != null && worker.isAlive()) return;
        worker = new Thread(new Runnable() {
            @Override public void run() { loop(); }
        }, "jarvins-fala");
        worker.setDaemon(true);
        worker.start();
    }

    private void loop() {
        while (true) {
            Item it;
            try {
                it = queue.take();
            } catch (InterruptedException e) {
                return;
            }
            try {
                play(it);
            } catch (Throwable ignored) { }
            boolean end;
            synchronized (idle) {
                pending--;
                end = pending == 0;
            }
            if (end) endSpeaking();
            synchronized (idle) {
                idle.notifyAll();
            }
        }
    }

    private void play(Item it) {
        boolean done = false;
        if (it.file != null) {
            File f = null;
            try {
                f = it.file.get(45, TimeUnit.SECONDS);
                playFile(f);
                done = true;
            } catch (Exception e) {
                done = false;
            } finally {
                if (f != null) f.delete();
            }
        }
        if (!done) speakAndroid(it.text);
    }

    private void beginSpeaking() {
        MusicPlayer.get(ctx).duck(true);
        Hub.state = Hub.SPEAKING;
        speaking = true;
        startPulse();
    }

    private void endSpeaking() {
        speaking = false;
        Hub.level = 0f;
        Hub.state = Hub.IDLE;
        MusicPlayer.get(ctx).duck(false);
    }

    // ---------- ElevenLabs ----------

    private byte[] eleven(String text, String key, String voice, String model) throws Exception {
        URL u = new URL("https://api.elevenlabs.io/v1/text-to-speech/" + URLEncoder.encode(voice, "UTF-8")
                + "?output_format=mp3_44100_64");
        HttpURLConnection c = (HttpURLConnection) u.openConnection();
        try {
            c.setRequestMethod("POST");
            c.setConnectTimeout(10000);
            c.setReadTimeout(60000);
            c.setDoOutput(true);
            c.setRequestProperty("xi-api-key", key);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Accept", "audio/mpeg");
            JSONObject b = new JSONObject();
            b.put("text", text);
            b.put("model_id", model.isEmpty() ? "eleven_flash_v2_5" : model);
            c.getOutputStream().write(b.toString().getBytes("UTF-8"));
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            return Net.readAll(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private void playFile(final File f) throws Exception {
        final CountDownLatch l = new CountDownLatch(1);
        final boolean[] ok = {true};
        main.post(new Runnable() {
            @Override public void run() {
                try {
                    mp = new MediaPlayer();
                    mp.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                    mp.setDataSource(f.getAbsolutePath());
                    mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                        @Override public void onCompletion(MediaPlayer m) { finish(l); }
                    });
                    mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                        @Override public boolean onError(MediaPlayer m, int w, int e) {
                            ok[0] = false;
                            finish(l);
                            return true;
                        }
                    });
                    mp.prepare();
                    attachVisualizer(mp.getAudioSessionId());
                    mp.start();
                } catch (Exception e) {
                    ok[0] = false;
                    finish(l);
                }
            }
        });
        l.await(120, TimeUnit.SECONDS);
        if (!ok[0]) throw new IOException("falha ao tocar a voz");
    }

    private void finish(CountDownLatch l) {
        try {
            if (viz != null) { viz.setEnabled(false); viz.release(); }
        } catch (Exception ignored) { }
        viz = null;
        vizOk = false;
        try {
            if (mp != null) mp.release();
        } catch (Exception ignored) { }
        mp = null;
        l.countDown();
    }

    private void attachVisualizer(int session) {
        try {
            viz = new Visualizer(session);
            viz.setCaptureSize(Visualizer.getCaptureSizeRange()[0]);
            viz.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override public void onWaveFormDataCapture(Visualizer v, byte[] wf, int sr) {
                    float sum = 0;
                    for (byte b : wf) sum += Math.abs((b & 0xff) - 128);
                    float lv = (sum / wf.length) / 128f * 4f;
                    Hub.level = Math.max(0f, Math.min(1f, lv));
                }
                @Override public void onFftDataCapture(Visualizer v, byte[] fft, int sr) { }
            }, Visualizer.getMaxCaptureRate() / 2, true, false);
            viz.setEnabled(true);
            vizOk = true;
        } catch (Throwable t) {
            vizOk = false;
        }
    }

    // ---------- voz do Android ----------

    private void ensureTts() {
        if (tts != null && ttsReady) return;
        final CountDownLatch l = new CountDownLatch(1);
        main.post(new Runnable() {
            @Override public void run() {
                tts = new TextToSpeech(ctx, new TextToSpeech.OnInitListener() {
                    @Override public void onInit(int status) {
                        if (status == TextToSpeech.SUCCESS) {
                            int r = tts.setLanguage(new Locale("pt", "BR"));
                            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                                tts.setLanguage(Locale.getDefault());
                            }
                            tts.setPitch(0.85f);
                            tts.setSpeechRate(1.0f);
                            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                                @Override public void onStart(String id) { }
                                @Override public void onDone(String id) {
                                    CountDownLatch u = utter;
                                    if (u != null) u.countDown();
                                }
                                @Override public void onError(String id) {
                                    CountDownLatch u = utter;
                                    if (u != null) u.countDown();
                                }
                            });
                            ttsReady = true;
                        }
                        l.countDown();
                    }
                });
            }
        });
        try {
            l.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) { }
    }

    private void speakAndroid(String text) {
        ensureTts();
        if (!ttsReady) return;
        int n = 0;
        int i = 0;
        while (i < text.length()) {
            int end = Math.min(text.length(), i + 450);
            if (end < text.length()) {
                int sp = text.lastIndexOf(' ', end);
                if (sp > i + 100) end = sp;
            }
            String chunk = text.substring(i, end).trim();
            i = end;
            if (chunk.isEmpty()) continue;
            utter = new CountDownLatch(1);
            tts.speak(chunk, TextToSpeech.QUEUE_FLUSH, null, "u" + (n++));
            try {
                utter.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) { }
        }
    }

    // ---------- pulsação da bolha quando não há dados reais de áudio ----------

    private void startPulse() {
        main.post(new Runnable() {
            @Override public void run() {
                if (!speaking) return;
                if (!vizOk) {
                    double s = Math.abs(Math.sin(System.nanoTime() / 1.4e8));
                    Hub.level = (float) (0.2 + 0.6 * s * (0.6 + 0.4 * rnd.nextFloat()));
                }
                main.postDelayed(this, 60);
            }
        });
    }
}
