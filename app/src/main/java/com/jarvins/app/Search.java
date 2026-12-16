package com.jarvins.app;

import android.content.Context;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Modo pesquisa: busca ao mesmo tempo TEXTO (resumo), SITES, IMAGENS e VÍDEOS, sem chave de API.
 * Cada parte chega quando fica pronta e avisa os ouvintes, então a tela vai se preenchendo sozinha.
 * Cada parte tem um plano B, porque buscadores mudam o formato das páginas de vez em quando.
 */
final class Search {
    private Search() {}

    private static final String UA = "Mozilla/5.0 (Linux; Android 11; SM-G960F) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    static final class Web { String title = "", url = "", snippet = "", domain = ""; }
    static final class Img { String thumb = "", full = "", title = "", page = ""; }
    static final class Vid { String id = "", title = "", channel = "", duration = "", thumb = ""; }

    interface Listener { void onUpdate(Result r); }

    static final class Result {
        final String query;
        final long at = System.currentTimeMillis();
        volatile String text = "";
        volatile String textSource = "";
        volatile String textImage = "";
        volatile String textUrl = "";
        final List<Web> web = new CopyOnWriteArrayList<>();
        final List<Img> imgs = new CopyOnWriteArrayList<>();
        final List<Vid> vids = new CopyOnWriteArrayList<>();
        volatile boolean textDone, webDone, imgDone, vidDone;
        final CountDownLatch textLatch = new CountDownLatch(1);
        private final CopyOnWriteArrayList<Listener> ls = new CopyOnWriteArrayList<>();

        Result(String q) { query = q; }

        void addListener(Listener l) { ls.add(l); }
        void removeListener(Listener l) { ls.remove(l); }

        void fire() {
            for (Listener l : ls) {
                try {
                    l.onUpdate(this);
                } catch (Exception ignored) { }
            }
        }
    }

    private static final Map<String, Result> CACHE = new LinkedHashMap<String, Result>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Result> e) {
            return size() > 8;
        }
    };
    private static final ExecutorService POOL = Executors.newFixedThreadPool(5);

    /** Começa (ou reaproveita, por 10 minutos) a busca. Volta na hora; as partes chegam depois. */
    static Result start(Context c, String query) {
        final String q = query.trim();
        final String key = Text.norm(q);
        synchronized (CACHE) {
            Result old = CACHE.get(key);
            if (old != null && System.currentTimeMillis() - old.at < 600000L) return old;
        }
        final Result r = new Result(q);
        synchronized (CACHE) {
            CACHE.put(key, r);
        }
        final Context app = c.getApplicationContext();
        POOL.execute(new Runnable() {
            @Override public void run() {
                try {
                    wiki(q, r);
                    if (r.text.isEmpty() && !Prefs.str(app, "server", "").trim().isEmpty()) {
                        String a = Brain.get(app).quickAnswer(q);
                        if (a != null && !a.trim().isEmpty()) {
                            r.text = a.trim();
                            r.textSource = "Resumo da IA";
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    r.textDone = true;
                    r.textLatch.countDown();
                    r.fire();
                }
            }
        });
        POOL.execute(new Runnable() {
            @Override public void run() {
                try { web(q, r); } catch (Throwable ignored) { }
                r.webDone = true;
                r.fire();
            }
        });
        POOL.execute(new Runnable() {
            @Override public void run() {
                try { images(q, r); } catch (Throwable ignored) { }
                r.imgDone = true;
                r.fire();
            }
        });
        POOL.execute(new Runnable() {
            @Override public void run() {
                try { videos(q, r); } catch (Throwable ignored) { }
                r.vidDone = true;
                r.fire();
            }
        });
        return r;
    }

    /** Espera o texto (ou, na falta dele, o primeiro trecho de site) para a IA falar um resumo. */
    static String awaitText(Result r, long ms) {
        try {
            r.textLatch.await(ms, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) { }
        if (!r.text.isEmpty()) return r.text;
        long end = System.currentTimeMillis() + 2500;
        while (!r.webDone && System.currentTimeMillis() < end) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException ignored) { }
        }
        for (Web w : r.web) if (!w.snippet.isEmpty()) return w.snippet;
        return "";
    }

    // ---------------------------------------------------------------- texto

    private static void wiki(String q, Result r) throws Exception {
        String u = "https://pt.wikipedia.org/w/api.php?action=query&format=json&generator=search&gsrsearch=" + enc(q)
                + "&gsrlimit=1&prop=extracts%7Cpageimages&exintro=1&explaintext=1&exsentences=4"
                + "&piprop=thumbnail&pithumbsize=480&redirects=1";
        JSONObject o = new JSONObject(Net.get(u, 8000));
        JSONObject qq = o.optJSONObject("query");
        JSONObject pages = qq == null ? null : qq.optJSONObject("pages");
        if (pages == null) return;
        Iterator<String> it = pages.keys();
        if (!it.hasNext()) return;
        JSONObject p = pages.getJSONObject(it.next());
        String title = p.optString("title", "");
        String ex = p.optString("extract", "").trim();
        if (ex.isEmpty() || !related(q, title)) return;
        r.textSource = "Wikipédia — " + title;
        r.textUrl = "https://pt.wikipedia.org/wiki/" + enc(title.replace(' ', '_'));
        JSONObject th = p.optJSONObject("thumbnail");
        if (th != null) r.textImage = th.optString("source", "");
        r.text = ex;
    }

    private static boolean related(String q, String title) {
        String t = Text.norm(title);
        for (String w : Text.norm(q).split(" ")) {
            if (w.length() >= 4 && (t.contains(w) || w.contains(t))) return true;
        }
        return Text.norm(q).equals(t);
    }

    // ---------------------------------------------------------------- sites

    private static void web(String q, Result r) {
        List<Web> out = new ArrayList<>();
        try { out.addAll(ddg(q)); } catch (Exception ignored) { }
        if (out.size() < 3) {
            try {
                for (Web w : bing(q)) if (!hasUrl(out, w.url)) out.add(w);
            } catch (Exception ignored) { }
        }
        if (out.isEmpty()) {
            try { out.addAll(wikiList(q)); } catch (Exception ignored) { }
        }
        for (int i = 0; i < out.size() && i < 10; i++) r.web.add(out.get(i));
    }

    private static boolean hasUrl(List<Web> l, String url) {
        for (Web w : l) if (w.url.equals(url)) return true;
        return false;
    }

    private static final Pattern DDG_A1 = Pattern.compile(
            "<a[^>]*class=\"[^\"]*result__a[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern DDG_A2 = Pattern.compile(
            "<a[^>]*href=\"([^\"]+)\"[^>]*class=\"[^\"]*result__a[^\"]*\"[^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern DDG_SNIP = Pattern.compile(
            "class=\"[^\"]*result__snippet[^\"]*\"[^>]*>(.*?)</(?:a|td|div)>", Pattern.DOTALL);

    private static List<Web> ddg(String q) throws Exception {
        String html = Net.getUa("https://html.duckduckgo.com/html/?q=" + enc(q) + "&kl=br-pt", 9000, UA, null);
        Matcher m = DDG_A1.matcher(html);
        List<String[]> tmp = new ArrayList<>();
        List<int[]> pos = new ArrayList<>();
        while (m.find() && tmp.size() < 14) {
            tmp.add(new String[]{m.group(1), m.group(2)});
            pos.add(new int[]{m.start(), m.end()});
        }
        if (tmp.isEmpty()) {
            m = DDG_A2.matcher(html);
            while (m.find() && tmp.size() < 14) {
                tmp.add(new String[]{m.group(1), m.group(2)});
                pos.add(new int[]{m.start(), m.end()});
            }
        }
        List<Web> out = new ArrayList<>();
        for (int i = 0; i < tmp.size(); i++) {
            int from = pos.get(i)[1];
            int to = i + 1 < tmp.size() ? pos.get(i + 1)[0] : html.length();
            Matcher sm = DDG_SNIP.matcher(html.substring(from, to));
            String snip = sm.find() ? clean(sm.group(1)) : "";
            String href = tmp.get(i)[0].replace("&amp;", "&");
            if (href.contains("duckduckgo.com/y.js")) continue;   // anúncio
            String url = ddgUrl(href);
            if (url == null) continue;
            Web w = new Web();
            w.url = url;
            w.title = clean(tmp.get(i)[1]);
            w.snippet = snip;
            w.domain = domain(url);
            if (!w.title.isEmpty()) out.add(w);
        }
        return out;
    }

    private static String ddgUrl(String h) {
        int i = h.indexOf("uddg=");
        if (i >= 0) {
            String v = h.substring(i + 5);
            int e = v.indexOf('&');
            if (e >= 0) v = v.substring(0, e);
            return dec(v);
        }
        if (h.startsWith("//")) return "https:" + h;
        if (h.startsWith("http")) return h;
        return null;
    }

    private static List<Web> bing(String q) throws Exception {
        String html = Net.getUa("https://www.bing.com/search?q=" + enc(q) + "&setlang=pt-BR&cc=BR", 9000, UA, null);
        Matcher blocks = Pattern.compile("<li class=\"b_algo\"[^>]*>(.*?)</li>", Pattern.DOTALL).matcher(html);
        Pattern pa = Pattern.compile("<h2[^>]*>\\s*<a[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", Pattern.DOTALL);
        Pattern pp = Pattern.compile("<p[^>]*>(.*?)</p>", Pattern.DOTALL);
        List<Web> out = new ArrayList<>();
        while (blocks.find() && out.size() < 10) {
            String b = blocks.group(1);
            Matcher a = pa.matcher(b);
            if (!a.find()) continue;
            Matcher p = pp.matcher(b);
            Web w = new Web();
            w.url = bingUrl(a.group(1).replace("&amp;", "&"));
            w.title = clean(a.group(2));
            w.snippet = p.find() ? clean(p.group(1)) : "";
            w.domain = domain(w.url);
            if (w.url.startsWith("http") && !w.title.isEmpty()) out.add(w);
        }
        return out;
    }

    private static String bingUrl(String h) {
        try {
            int i = h.indexOf("&u=");
            if (i < 0) i = h.indexOf("?u=");
            if (h.contains("bing.com/ck/a") && i >= 0) {
                String v = h.substring(i + 3);
                int e = v.indexOf('&');
                if (e >= 0) v = v.substring(0, e);
                if (v.startsWith("a1")) {
                    byte[] b = Base64.decode(v.substring(2), Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
                    return new String(b, "UTF-8");
                }
            }
        } catch (Exception ignored) { }
        return h;
    }

    private static List<Web> wikiList(String q) throws Exception {
        JSONObject o = new JSONObject(Net.get("https://pt.wikipedia.org/w/api.php?action=query&list=search&srsearch="
                + enc(q) + "&srlimit=6&format=json", 8000));
        JSONArray a = o.getJSONObject("query").getJSONArray("search");
        List<Web> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject it = a.getJSONObject(i);
            Web w = new Web();
            w.title = it.optString("title", "");
            w.url = "https://pt.wikipedia.org/wiki/" + enc(w.title.replace(' ', '_'));
            w.snippet = clean(it.optString("snippet", ""));
            w.domain = "pt.wikipedia.org";
            out.add(w);
        }
        return out;
    }

    // ---------------------------------------------------------------- imagens

    private static void images(String q, Result r) {
        try { ddgImages(q, r); } catch (Exception ignored) { }
        if (r.imgs.size() < 4) {
            try { commons(q, r); } catch (Exception ignored) { }
        }
    }

    private static void ddgImages(String q, Result r) throws Exception {
        String page = Net.getUa("https://duckduckgo.com/?q=" + enc(q) + "&iax=images&ia=images", 8000, UA, null);
        Matcher m = Pattern.compile("vqd=[\"']?([0-9-]+)").matcher(page);
        if (!m.find()) return;
        String js = Net.getUa("https://duckduckgo.com/i.js?l=br-pt&o=json&q=" + enc(q) + "&vqd=" + m.group(1)
                + "&f=,,,,,&p=1", 8000, UA, "https://duckduckgo.com/");
        JSONArray arr = new JSONObject(js).optJSONArray("results");
        if (arr == null) return;
        for (int i = 0; i < arr.length() && i < 24; i++) {
            JSONObject o = arr.getJSONObject(i);
            Img im = new Img();
            im.thumb = o.optString("thumbnail", "");
            im.full = o.optString("image", "");
            im.title = o.optString("title", "");
            im.page = o.optString("url", "");
            if (!im.thumb.isEmpty()) r.imgs.add(im);
            if (i == 7) r.fire();
        }
    }

    private static void commons(String q, Result r) throws Exception {
        String u = "https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search&gsrnamespace=6"
                + "&gsrsearch=" + enc(q) + "&gsrlimit=14&prop=imageinfo&iiprop=url&iiurlwidth=360";
        JSONObject qq = new JSONObject(Net.get(u, 8000)).optJSONObject("query");
        JSONObject pages = qq == null ? null : qq.optJSONObject("pages");
        if (pages == null) return;
        Iterator<String> it = pages.keys();
        while (it.hasNext()) {
            JSONObject p = pages.getJSONObject(it.next());
            JSONArray ii = p.optJSONArray("imageinfo");
            if (ii == null || ii.length() == 0) continue;
            JSONObject f = ii.getJSONObject(0);
            Img im = new Img();
            im.thumb = f.optString("thumburl", "");
            im.full = f.optString("url", "");
            im.page = f.optString("descriptionurl", "");
            String t = p.optString("title", "").replaceFirst("^[^:]*:", "");
            im.title = t.replaceFirst("\\.[A-Za-z0-9]+$", "");
            if (!im.thumb.isEmpty()) r.imgs.add(im);
        }
    }

    // ---------------------------------------------------------------- vídeos

    private static void videos(String q, Result r) {
        try { youtube(q, r); } catch (Exception ignored) { }
        if (r.vids.isEmpty()) {
            try { piped(q, r); } catch (Exception ignored) { }
        }
    }

    private static void youtube(String q, Result r) throws Exception {
        String html = Net.getUa("https://www.youtube.com/results?search_query=" + enc(q) + "&hl=pt-BR&gl=BR", 10000, UA, null);
        Matcher m = Pattern.compile("\"videoRenderer\":\\{\"videoId\":\"([\\w-]{11})\"").matcher(html);
        Set<String> seen = new HashSet<>();
        while (m.find() && r.vids.size() < 10) {
            String id = m.group(1);
            if (!seen.add(id)) continue;
            String seg = html.substring(m.end(), Math.min(html.length(), m.end() + 4000));
            String title = unjson(first(seg, "\"title\":\\{\"runs\":\\[\\{\"text\":\"((?:[^\"\\\\]|\\\\.)*)\""));
            String chan = unjson(first(seg, "\"ownerText\":\\{\"runs\":\\[\\{\"text\":\"((?:[^\"\\\\]|\\\\.)*)\""));
            String len = first(seg, "\"simpleText\":\"(\\d{1,2}(?::\\d{2}){1,2})\"");
            if (title.isEmpty()) continue;
            Vid v = new Vid();
            v.id = id;
            v.title = title;
            v.channel = chan;
            v.duration = len;
            v.thumb = "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg";
            r.vids.add(v);
            if (r.vids.size() == 4) r.fire();
        }
    }

    private static void piped(String q, Result r) throws Exception {
        String js = Net.get("https://pipedapi.kavin.rocks/search?q=" + enc(q) + "&filter=videos", 9000);
        JSONArray a = new JSONObject(js).optJSONArray("items");
        if (a == null) return;
        for (int i = 0; i < a.length() && r.vids.size() < 10; i++) {
            JSONObject o = a.getJSONObject(i);
            String url = o.optString("url", "");
            int k = url.indexOf("v=");
            if (k < 0) continue;
            Vid v = new Vid();
            v.id = url.substring(k + 2);
            v.title = o.optString("title", "");
            v.channel = o.optString("uploaderName", "");
            int sec = o.optInt("duration", 0);
            v.duration = sec > 0 ? (sec / 60) + ":" + (sec % 60 < 10 ? "0" : "") + (sec % 60) : "";
            v.thumb = o.optString("thumbnail", "");
            if (!v.title.isEmpty()) r.vids.add(v);
        }
    }

    // ---------------------------------------------------------------- utilidades

    private static String first(String s, String regex) {
        Matcher m = Pattern.compile(regex).matcher(s);
        return m.find() ? m.group(1) : "";
    }

    /** Desfaz o escape de uma string JSON (\" \\ \u0026 ...). */
    private static String unjson(String s) {
        if (s == null || s.isEmpty()) return "";
        try {
            return new JSONObject("{\"a\":\"" + s + "\"}").getString("a");
        } catch (Exception e) {
            return s;
        }
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static String dec(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    static String domain(String url) {
        try {
            String h = new java.net.URL(url).getHost();
            return h.startsWith("www.") ? h.substring(4) : h;
        } catch (Exception e) {
            return "";
        }
    }

    /** Tira tags e entidades HTML de um trecho. */
    static String clean(String s) {
        if (s == null) return "";
        s = s.replaceAll("(?s)<[^>]*>", "");
        s = s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'")
                .replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
                .replace("&#x2F;", "/").replace("&hellip;", "…");
        return s.replaceAll("\\s+", " ").trim();
    }
}
