package com.jarvins.app;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Player de músicas do próprio app (músicas do celular + favoritas). */
final class MusicPlayer {
    static final class Track {
        long id;
        String title;
        String artist;
        String norm;
        Uri uri;
    }

    private static MusicPlayer inst;

    static synchronized MusicPlayer get(Context c) {
        if (inst == null) inst = new MusicPlayer(c.getApplicationContext());
        return inst;
    }

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaPlayer mp;
    private List<Track> library;
    private List<Track> queue = new ArrayList<>();
    private int idx = -1;
    private volatile boolean playing = false;
    private volatile boolean ducked = false;
    private String nowTitle = "";
    private AudioFocusRequest focus;

    private MusicPlayer(Context c) {
        ctx = c;
    }

    // ---------- biblioteca e favoritas ----------

    synchronized List<Track> library(boolean refresh) {
        if (library != null && !refresh) return library;
        List<Track> out = new ArrayList<>();
        Cursor cur = null;
        try {
            String[] proj = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST};
            cur = ctx.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj,
                    MediaStore.Audio.Media.IS_MUSIC + "!=0 AND " + MediaStore.Audio.Media.DURATION + ">30000",
                    null, MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC");
            if (cur != null) {
                while (cur.moveToNext()) {
                    Track t = new Track();
                    t.id = cur.getLong(0);
                    t.title = cur.getString(1) == null ? "" : cur.getString(1);
                    t.artist = cur.getString(2) == null ? "" : cur.getString(2);
                    t.norm = Text.norm(t.title + " " + t.artist);
                    t.uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, t.id);
                    out.add(t);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        library = out;
        return out;
    }

    Set<Long> favoriteIds() {
        Set<Long> s = new HashSet<>();
        String raw = Prefs.str(ctx, "fav", "");
        for (String p : raw.split(",")) {
            try {
                if (!p.trim().isEmpty()) s.add(Long.parseLong(p.trim()));
            } catch (NumberFormatException ignored) { }
        }
        return s;
    }

    void saveFavorites(Set<Long> ids) {
        StringBuilder sb = new StringBuilder();
        for (Long id : ids) {
            if (sb.length() > 0) sb.append(',');
            sb.append(id);
        }
        Prefs.putStr(ctx, "fav", sb.toString());
    }

    // ---------- comandos ----------

    int favoriteCount() {
        Set<Long> fav = favoriteIds();
        int n = 0;
        for (Track t : library(false)) if (fav.contains(t.id)) n++;
        return n;
    }

    int normalCount() {
        return library(false).size() - favoriteCount();
    }

    /** modo: 1 = favoritas, 2 = normais (as que não são favoritas), 3 = todas. false se não há nenhuma. */
    boolean playKind(int mode, boolean shuffle) {
        if (library(false).isEmpty()) library(true);
        Set<Long> fav = favoriteIds();
        List<Track> q = new ArrayList<>();
        for (Track t : library(false)) {
            boolean f = fav.contains(t.id);
            if (mode == 3 || (mode == 1 && f) || (mode == 2 && !f)) q.add(t);
        }
        if (q.isEmpty()) return false;
        if (shuffle) Collections.shuffle(q);
        startQueue(q, 0);
        return true;
    }

    /** Toca as favoritas (embaralhadas). false se não há nenhuma. */
    boolean playFavorites(boolean shuffle) {
        return playKind(1, shuffle);
    }

    /** Toca o que combina com a busca (as favoritas primeiro). Retorna o título que começou ou null. */
    String playQuery(String query) {
        String q = Text.norm(query);
        if (q.isEmpty()) return null;
        String[] words = q.split(" ");
        Set<Long> fav = favoriteIds();
        List<Track> hits = new ArrayList<>();
        List<Track> rest = new ArrayList<>();
        for (Track t : library(false)) {
            boolean all = true;
            for (String w : words) {
                if (!t.norm.contains(w)) { all = false; break; }
            }
            if (all) (fav.contains(t.id) ? hits : rest).add(t);
        }
        hits.addAll(rest);
        if (hits.isEmpty()) return null;
        startQueue(hits, 0);
        return hits.get(0).title;
    }

    private void startQueue(final List<Track> q, final int start) {
        runMain(new Runnable() {
            @Override public void run() {
                queue = q;
                idx = start;
                playCurrent();
            }
        });
    }

    private void playCurrent() {
        releasePlayer();
        if (idx < 0 || idx >= queue.size()) { playing = false; return; }
        Track t = queue.get(idx);
        try {
            requestFocus();
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            mp.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK);
            mp.setDataSource(ctx, t.uri);
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer m) { next(); }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer m, int what, int extra) {
                    next();
                    return true;
                }
            });
            mp.prepare();
            float v = ducked ? 0.18f : 1f;
            mp.setVolume(v, v);
            mp.start();
            playing = true;
            nowTitle = t.title + (t.artist.isEmpty() || t.artist.equals("<unknown>") ? "" : ", de " + t.artist);
        } catch (Exception e) {
            playing = false;
            releasePlayer();
        }
    }

    void next() {
        runMain(new Runnable() {
            @Override public void run() {
                if (queue.isEmpty()) return;
                idx = (idx + 1) % queue.size();
                playCurrent();
            }
        });
    }

    void prev() {
        runMain(new Runnable() {
            @Override public void run() {
                if (queue.isEmpty()) return;
                idx = (idx - 1 + queue.size()) % queue.size();
                playCurrent();
            }
        });
    }

    void pause() {
        runMain(new Runnable() {
            @Override public void run() {
                try {
                    if (mp != null && mp.isPlaying()) mp.pause();
                } catch (Exception ignored) { }
                playing = false;
            }
        });
    }

    void resume() {
        runMain(new Runnable() {
            @Override public void run() {
                try {
                    if (mp != null && !mp.isPlaying()) {
                        requestFocus();
                        mp.start();
                        playing = true;
                    }
                } catch (Exception ignored) { }
            }
        });
    }

    void stop() {
        runMain(new Runnable() {
            @Override public void run() {
                releasePlayer();
                queue = new ArrayList<>();
                idx = -1;
                playing = false;
            }
        });
    }

    boolean hasQueue() {
        return !queue.isEmpty() && mp != null;
    }

    boolean isPlaying() {
        return playing;
    }

    String nowPlaying() {
        return playing || hasQueue() ? nowTitle : "";
    }

    /** Abaixa o volume enquanto a IA fala ou escuta. */
    void duck(final boolean on) {
        ducked = on;
        runMain(new Runnable() {
            @Override public void run() {
                try {
                    if (mp != null) {
                        float v = on ? 0.18f : 1f;
                        mp.setVolume(v, v);
                    }
                } catch (Exception ignored) { }
            }
        });
    }

    // ---------- internos ----------

    private void releasePlayer() {
        try {
            if (mp != null) {
                mp.release();
            }
        } catch (Exception ignored) { }
        mp = null;
    }

    private void requestFocus() {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (focus == null) {
                focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                        .setOnAudioFocusChangeListener(new AudioManager.OnAudioFocusChangeListener() {
                            @Override public void onAudioFocusChange(int change) {
                                if (change == AudioManager.AUDIOFOCUS_LOSS
                                        || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                                    pause();
                                }
                            }
                        }).build();
            }
            am.requestAudioFocus(focus);
        } catch (Exception ignored) { }
    }

    private void runMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else main.post(r);
    }
}
