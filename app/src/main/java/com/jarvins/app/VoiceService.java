package com.jarvins.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import org.json.JSONObject;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Fica ouvindo em segundo plano. Acorda com "jarvin"/"batom" (modelo offline Vosk) ou com duas palmas.
 * Ao acordar: ouve o comando (Google se disponível, senão Vosk), executa, responde por VOZ, e se não ouviu
 * nenhum comando, toca as músicas favoritas.
 */
public class VoiceService extends Service {
    static final String A_LISTEN = "com.jarvins.app.LISTEN";
    static final String A_STOP = "com.jarvins.app.STOP";
    static final String A_RELOAD = "com.jarvins.app.RELOAD";
    private static final String CH = "jarvins_ouvindo";
    private static final int NID = 17;

    private static final int EV_RESTART = 0;
    private static final int EV_WAKE_GOOGLE = 1;
    private static final int EV_COMMAND = 2;
    private static final int EV_TIMEOUT = 3;

    static volatile boolean alive = false;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Thread worker;
    private volatile boolean running = false;
    private volatile boolean reload = false;
    private volatile boolean forceListen = false;
    private volatile boolean manualWake = false;
    private volatile String sayFirst = null;
    private volatile String evCmd = null;

    private Model model;
    private Recognizer rec;
    private final List<String> wakeWords = new ArrayList<>();

    // ---------- API estática ----------

    static void start(Context c) {
        try {
            Intent i = new Intent(c, VoiceService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception ignored) { }
    }

    static void listen(Context c, String say) {
        try {
            Intent i = new Intent(c, VoiceService.class).setAction(A_LISTEN);
            if (say != null) i.putExtra("say", say);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception ignored) { }
    }

    static void reload(Context c) {
        try {
            Intent i = new Intent(c, VoiceService.class).setAction(A_RELOAD);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception ignored) { }
    }

    // ---------- ciclo de vida ----------

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent in, int flags, int startId) {
        try {
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 29) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else startForeground(NID, n);
        } catch (Exception e) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String action = in == null ? null : in.getAction();
        if (A_STOP.equals(action)) {
            running = false;
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (A_LISTEN.equals(action)) {
            String say = in.getStringExtra("say");
            manualWake = true;
            forceListen = true;
            if (say != null) {
                sayFirst = say;
                reload = true;
            }
        }
        if (A_RELOAD.equals(action)) reload = true;
        if (worker == null || !worker.isAlive()) {
            running = true;
            worker = new Thread(new Runnable() {
                @Override public void run() { runLoop(); }
            }, "jarvins-voz");
            worker.start();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        alive = false;
        super.onDestroy();
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CH, "Jarvins ouvindo", NotificationManager.IMPORTANCE_LOW));
        }
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, VoiceService.class).setAction(A_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CH)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Jarvins ouvindo")
                .setContentText("Diga “Jarvin” ou “batom”, ou bata duas palmas")
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Parar", stop).build());
        return b.build();
    }

    // ---------- laço principal ----------

    private void runLoop() {
        alive = true;
        try {
            initVosk();
            while (running) {
                loadWakeWords();
                String say = sayFirst;
                if (say != null) {
                    sayFirst = null;
                    Speaker.get(this).speak(say);
                }
                int ev;
                try {
                    ev = session();
                } catch (Throwable t) {
                    ev = EV_RESTART;
                    sleepQ(2000);
                }
                if (!running) break;
                switch (ev) {
                    case EV_WAKE_GOOGLE:
                        finishCommand(googleListen());
                        break;
                    case EV_COMMAND:
                        finishCommand(evCmd);
                        break;
                    case EV_TIMEOUT:
                        finishCommand(null);
                        break;
                    default:
                        break;
                }
            }
        } finally {
            alive = false;
            try {
                if (rec != null) rec.close();
                if (model != null) model.close();
            } catch (Throwable ignored) { }
            rec = null;
            model = null;
        }
    }

    /** Escuta o microfone até acontecer um evento (acordou, comando, tempo esgotado ou reinício). */
    private int session() throws Exception {
        final int sr = 16000;
        int min = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord ar = new AudioRecord(MediaRecorder.AudioSource.MIC, sr, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, Math.max(min, sr * 2));
        if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
            ar.release();
            sleepQ(3000);
            return EV_RESTART;
        }
        ClapDetector clap = new ClapDetector(Prefs.intv(this, "clap_thr", 6000));
        if (rec != null) rec.reset();
        byte[] buf = new byte[3200];
        boolean cmdMode = false;
        long deadline = 0;
        ar.startRecording();
        try {
            while (running) {
                if (reload) {
                    reload = false;
                    return EV_RESTART;
                }
                int n = ar.read(buf, 0, buf.length);
                if (n < 0) return EV_RESTART;
                if (n == 0) continue;
                long now = SystemClock.elapsedRealtime();
                boolean wake = false;

                if (forceListen) {
                    forceListen = false;
                    wake = true;
                } else if (!cmdMode && clap.feed(buf, n, now)) {
                    MusicPlayer mu = MusicPlayer.get(this);
                    if (mu.isPlaying()) {
                        mu.pause();
                        continue;
                    }
                    wake = true;
                    manualWake = false;
                }

                String text = null;
                boolean fin = false;
                if (rec != null) {
                    fin = rec.acceptWaveForm(buf, n);
                    text = jtext(fin ? rec.getResult() : rec.getPartialResult(), fin ? "text" : "partial");
                }
                if (cmdMode) Hub.level = Math.min(1f, rms(buf, n) / 5000f);

                if (!cmdMode && !wake && text != null && !text.isEmpty() && wakeEnd(text) >= 0) {
                    wake = true;
                    manualWake = false;
                }
                if (wake) {
                    onWake();
                    if (googleOk()) return EV_WAKE_GOOGLE;
                    cmdMode = true;
                    deadline = now + 8000;
                }
                if (cmdMode) {
                    if (text != null && !text.isEmpty()) {
                        deadline = Math.max(deadline, now + 3500);
                        if (fin) {
                            String c = stripWake(text);
                            if (!c.isEmpty()) {
                                evCmd = c;
                                return EV_COMMAND;
                            }
                        }
                    }
                    if (now > deadline) return EV_TIMEOUT;
                }
            }
            return EV_RESTART;
        } finally {
            try { ar.stop(); } catch (Exception ignored) { }
            ar.release();
        }
    }

    private void onWake() {
        Hub.state = Hub.LISTENING;
        MusicPlayer.get(this).duck(true);
        try {
            final ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 60);
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 150);
            main.postDelayed(new Runnable() {
                @Override public void run() { tg.release(); }
            }, 400);
        } catch (Exception ignored) { }
        if (Prefs.bool(this, "open_on_wake", true) && !Hub.uiVisible) {
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        Intent i = new Intent(VoiceService.this, MainActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                .putExtra("wake", true);
                        startActivity(i);
                    } catch (Exception ignored) { }
                    if (!Hub.uiVisible && Root.available()) {
                        Root.run("am start --user 0 -n com.jarvins.app/.MainActivity --ez wake true", 10);
                    }
                }
            }).start();
        }
    }

    /** Depois de ouvir (ou não) o comando: executa, fala a resposta e, sem comando, toca as favoritas. */
    private void finishCommand(String cmd) {
        MusicPlayer mu = MusicPlayer.get(this);
        boolean manual = manualWake;
        manualWake = false;
        if (cmd == null || cmd.trim().isEmpty()) {
            mu.duck(false);
            Hub.state = Hub.IDLE;
            Hub.level = 0f;
            if (!manual && !mu.isPlaying()) {
                if (!mu.playFavorites(true)) {
                    Speaker.get(this).speak("Você ainda não escolheu músicas favoritas. Abra as configurações do Jarvins para escolher.");
                }
            }
            return;
        }
        Hub.state = Hub.THINKING;
        String reply;
        try {
            reply = Brain.get(this).handle(cmd);
        } catch (Throwable t) {
            reply = "Tive um erro ao executar isso.";
        }
        if (reply != null && !reply.trim().isEmpty()) {
            Speaker.get(this).speak(reply);
        }
        mu.duck(false);
        Hub.state = Hub.IDLE;
        Hub.level = 0f;
        sleepQ(400);
    }

    // ---------- reconhecimento do Google (comando) ----------

    private boolean googleOk() {
        try {
            return Prefs.bool(this, "use_google", true) && SpeechRecognizer.isRecognitionAvailable(this);
        } catch (Exception e) {
            return false;
        }
    }

    private String googleListen() {
        final String[] out = {null};
        final CountDownLatch latch = new CountDownLatch(1);
        final SpeechRecognizer[] holder = new SpeechRecognizer[1];
        main.post(new Runnable() {
            @Override public void run() {
                try {
                    final SpeechRecognizer sr = SpeechRecognizer.createSpeechRecognizer(VoiceService.this);
                    holder[0] = sr;
                    sr.setRecognitionListener(new RecognitionListener() {
                        @Override public void onReadyForSpeech(Bundle b) { }
                        @Override public void onBeginningOfSpeech() { }
                        @Override public void onRmsChanged(float rms) {
                            Hub.level = Math.max(0f, Math.min(1f, (rms + 2f) / 12f));
                        }
                        @Override public void onBufferReceived(byte[] b) { }
                        @Override public void onEndOfSpeech() { }
                        @Override public void onError(int e) {
                            try { sr.destroy(); } catch (Exception ignored) { }
                            latch.countDown();
                        }
                        @Override public void onResults(Bundle b) {
                            ArrayList<String> l = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                            if (l != null && !l.isEmpty()) out[0] = l.get(0);
                            try { sr.destroy(); } catch (Exception ignored) { }
                            latch.countDown();
                        }
                        @Override public void onPartialResults(Bundle b) { }
                        @Override public void onEvent(int t, Bundle b) { }
                    });
                    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
                    sr.startListening(i);
                } catch (Exception e) {
                    latch.countDown();
                }
            }
        });
        try {
            if (!latch.await(15, TimeUnit.SECONDS)) {
                main.post(new Runnable() {
                    @Override public void run() {
                        try {
                            if (holder[0] != null) holder[0].destroy();
                        } catch (Exception ignored) { }
                    }
                });
            }
        } catch (InterruptedException ignored) { }
        return out[0] == null ? null : Text.norm(out[0]).isEmpty() ? null : out[0];
    }

    // ---------- palavras de ativação ----------

    private void loadWakeWords() {
        wakeWords.clear();
        for (String w : Prefs.str(this, "wake_words", "jarvin,jarvis,batom").split(",")) {
            String n = Text.norm(w);
            if (!n.isEmpty()) wakeWords.add(n);
        }
    }

    /** Índice (da palavra) onde termina a palavra de ativação no texto, ou -1. */
    private int wakeEnd(String text) {
        String[] tk = Text.norm(text).split(" ");
        for (int i = 0; i < tk.length; i++) {
            for (String w : wakeWords) {
                if (Text.wakeMatch(tk[i], w)) return i;
                if (i + 1 < tk.length && Text.wakeMatch(tk[i] + tk[i + 1], w)) return i + 1;
            }
        }
        return -1;
    }

    private String stripWake(String text) {
        String n = Text.norm(text);
        int e = wakeEnd(n);
        if (e < 0) return n;
        String[] tk = n.split(" ");
        StringBuilder sb = new StringBuilder();
        for (int i = e + 1; i < tk.length; i++) sb.append(tk[i]).append(' ');
        return sb.toString().trim();
    }

    // ---------- Vosk (modelo offline) ----------

    private void initVosk() {
        try {
            String[] top = getAssets().list("model-pt");
            if (top == null || top.length == 0) return;
            File base = new File(getFilesDir(), "vosk");
            File dir = new File(base, "model-pt");
            File ok = new File(base, "ready_v1");
            if (!ok.exists()) {
                deleteRec(dir);
                copyAssets("model-pt", dir);
                ok.createNewFile();
            }
            LibVosk.setLogLevel(LogLevel.WARNINGS);
            model = new Model(dir.getAbsolutePath());
            rec = new Recognizer(model, 16000.0f);
        } catch (Throwable t) {
            rec = null;
            model = null;
        }
    }

    private void copyAssets(String path, File out) throws IOException {
        String[] list = getAssets().list(path);
        if (list != null && list.length > 0) {
            out.mkdirs();
            for (String s : list) copyAssets(path + "/" + s, new File(out, s));
        } else {
            File parent = out.getParentFile();
            if (parent != null) parent.mkdirs();
            InputStream in = getAssets().open(path);
            OutputStream os = new FileOutputStream(out);
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) os.write(b, 0, n);
            os.close();
            in.close();
        }
    }

    private void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRec(k);
        f.delete();
    }

    // ---------- utilidades ----------

    private static String jtext(String json, String key) {
        try {
            return new JSONObject(json).optString(key, "").trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static float rms(byte[] b, int n) {
        double s = 0;
        int cnt = 0;
        for (int i = 0; i + 1 < n; i += 2) {
            short v = (short) ((b[i] & 0xff) | (b[i + 1] << 8));
            s += (double) v * v;
            cnt++;
        }
        return cnt == 0 ? 0f : (float) Math.sqrt(s / cnt);
    }

    private static void sleepQ(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) { }
    }
}
