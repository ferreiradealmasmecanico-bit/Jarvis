package com.jarvins.app;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * O "modo pesquisa" na tela: resumo em texto, imagens, vídeos e sites, preenchidos conforme chegam.
 * Serve tanto para a tela cheia (SearchActivity) quanto para dentro da bolha sobre outros apps.
 */
final class SearchCard extends LinearLayout implements Search.Listener {
    interface Callback {
        void openUrl(String url, String title);
        void openVideo(String id);
    }

    private static final int TXT = 0xFFB8F3FF;
    private static final int MUTED = 0x99B8F3FF;
    private static final int ACCENT = 0xFF2FB8FF;

    private final Search.Result res;
    private final Callback cb;
    private String tab;
    private final LinearLayout secText, secImgs, secVids, secWeb;
    private final TextView[] tabs = new TextView[4];
    private static final String[] TAB_KEYS = {"all", "images", "videos", "sites"};
    private static final String[] TAB_LABELS = {"Tudo", "Imagens", "Vídeos", "Sites"};

    SearchCard(Context c, Search.Result r, String tab, Callback cb) {
        super(c);
        this.res = r;
        this.cb = cb;
        this.tab = tab == null ? "all" : tab;
        setOrientation(VERTICAL);

        TextView head = label("Resultados para “" + r.query + "”", 15, TXT);
        head.setPadding(0, 0, 0, dp(6));
        addView(head);

        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(HORIZONTAL);
        for (int i = 0; i < 4; i++) {
            final String key = TAB_KEYS[i];
            TextView t = label(TAB_LABELS[i], 13, TXT);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(12), dp(6), dp(12), dp(6));
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { setTab(key); }
            });
            LayoutParams lp = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = dp(4);
            bar.addView(t, lp);
            tabs[i] = t;
        }
        addView(bar);

        secText = section();
        secImgs = section();
        secVids = section();
        secWeb = section();
        render();
        r.addListener(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        res.removeListener(this);
    }

    @Override
    public void onUpdate(Search.Result r) {
        post(new Runnable() {
            @Override public void run() { render(); }
        });
    }

    void setTab(String t) {
        tab = t;
        render();
    }

    private LinearLayout section() {
        LinearLayout l = new LinearLayout(getContext());
        l.setOrientation(VERTICAL);
        l.setPadding(0, dp(10), 0, 0);
        addView(l);
        return l;
    }

    private boolean show(String key) {
        return tab.equals("all") || tab.equals(key);
    }

    private void render() {
        for (int i = 0; i < 4; i++) {
            boolean on = TAB_KEYS[i].equals(tab);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(16));
            g.setColor(on ? 0x66104A8A : 0x22104A8A);
            g.setStroke(dp(1), on ? ACCENT : 0x552FB8FF);
            tabs[i].setBackground(g);
        }
        secText.setVisibility(show("text") || tab.equals("all") ? VISIBLE : GONE);
        secImgs.setVisibility(show("images") ? VISIBLE : GONE);
        secVids.setVisibility(show("videos") ? VISIBLE : GONE);
        secWeb.setVisibility(show("sites") ? VISIBLE : GONE);
        fillText();
        fillImages();
        fillVideos();
        fillSites();
    }

    // ---------- texto ----------

    private void fillText() {
        secText.removeAllViews();
        if (!tab.equals("all")) return;
        String text = res.text;
        if (text.isEmpty()) {
            secText.addView(label(res.textDone ? "Sem resumo em texto para essa busca." : "Buscando um resumo…", 13, MUTED));
            return;
        }
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(HORIZONTAL);
        if (!res.textImage.isEmpty()) {
            ImageView iv = new ImageView(getContext());
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            LayoutParams ilp = new LayoutParams(dp(96), dp(96));
            ilp.rightMargin = dp(10);
            row.addView(iv, ilp);
            ImageLoader.load(iv, res.textImage, 320);
        }
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(VERTICAL);
        col.addView(label(text, 14, 0xFFFFFFFF));
        TextView src = label(res.textSource.isEmpty() ? "" : res.textSource, 12, ACCENT);
        src.setPadding(0, dp(4), 0, 0);
        if (!res.textUrl.isEmpty()) {
            final String u = res.textUrl;
            final String ttl = res.textSource;
            src.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { cb.openUrl(u, ttl); }
            });
        }
        col.addView(src);
        row.addView(col, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        secText.addView(row);
    }

    // ---------- imagens ----------

    private void fillImages() {
        secImgs.removeAllViews();
        if (!show("images")) return;
        secImgs.addView(label("Imagens", 13, ACCENT));
        if (res.imgs.isEmpty()) {
            secImgs.addView(label(res.imgDone ? "Nenhuma imagem encontrada." : "Buscando imagens…", 13, MUTED));
            return;
        }
        if (tab.equals("all")) {
            HorizontalScrollView hs = new HorizontalScrollView(getContext());
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(HORIZONTAL);
            int n = 0;
            for (Search.Img im : res.imgs) {
                if (n++ >= 14) break;
                row.addView(imageTile(im, 112));
            }
            hs.addView(row);
            secImgs.addView(hs);
        } else {
            LinearLayout row = null;
            int n = 0;
            for (Search.Img im : res.imgs) {
                if (n % 3 == 0) {
                    row = new LinearLayout(getContext());
                    row.setOrientation(HORIZONTAL);
                    secImgs.addView(row);
                }
                row.addView(imageTile(im, 104));
                n++;
            }
        }
    }

    private View imageTile(final Search.Img im, int sizeDp) {
        ImageView iv = new ImageView(getContext());
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x33104A8A);
        iv.setBackground(bg);
        LayoutParams lp = new LayoutParams(dp(sizeDp), dp(sizeDp));
        lp.setMargins(0, dp(6), dp(6), 0);
        iv.setLayoutParams(lp);
        ImageLoader.load(iv, im.thumb, 360);
        iv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                cb.openUrl(im.full.isEmpty() ? im.thumb : im.full, im.title);
            }
        });
        return iv;
    }

    // ---------- vídeos ----------

    private void fillVideos() {
        secVids.removeAllViews();
        if (!show("videos")) return;
        secVids.addView(label("Vídeos", 13, ACCENT));
        if (res.vids.isEmpty()) {
            secVids.addView(label(res.vidDone ? "Nenhum vídeo encontrado." : "Buscando vídeos…", 13, MUTED));
            return;
        }
        int n = 0;
        int max = tab.equals("all") ? 4 : 10;
        for (final Search.Vid v : res.vids) {
            if (n++ >= max) break;
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(HORIZONTAL);
            row.setPadding(0, dp(6), 0, dp(2));
            ImageView iv = new ImageView(getContext());
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0x33104A8A);
            iv.setBackground(bg);
            LayoutParams ilp = new LayoutParams(dp(128), dp(72));
            ilp.rightMargin = dp(10);
            row.addView(iv, ilp);
            ImageLoader.load(iv, v.thumb, 360);
            LinearLayout col = new LinearLayout(getContext());
            col.setOrientation(VERTICAL);
            col.addView(label("▶ " + v.title, 14, 0xFFFFFFFF));
            String sub = v.channel + (v.duration.isEmpty() ? "" : "  •  " + v.duration);
            col.addView(label(sub, 12, MUTED));
            row.addView(col, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View x) { cb.openVideo(v.id); }
            });
            secVids.addView(row);
        }
    }

    // ---------- sites ----------

    private void fillSites() {
        secWeb.removeAllViews();
        if (!show("sites")) return;
        secWeb.addView(label("Sites", 13, ACCENT));
        if (res.web.isEmpty()) {
            secWeb.addView(label(res.webDone ? "Nenhum site encontrado." : "Buscando sites…", 13, MUTED));
            return;
        }
        int n = 0;
        int max = tab.equals("all") ? 5 : 10;
        for (final Search.Web w : res.web) {
            if (n++ >= max) break;
            LinearLayout col = new LinearLayout(getContext());
            col.setOrientation(VERTICAL);
            col.setPadding(0, dp(8), 0, dp(4));
            col.addView(label(w.domain, 12, MUTED));
            TextView t = label(w.title, 15, ACCENT);
            col.addView(t);
            if (!w.snippet.isEmpty()) col.addView(label(w.snippet, 13, 0xFFDDEEFF));
            col.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { cb.openUrl(w.url, w.title); }
            });
            secWeb.addView(col);
        }
    }

    // ---------- helpers ----------

    private TextView label(String s, int sp, int color) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
