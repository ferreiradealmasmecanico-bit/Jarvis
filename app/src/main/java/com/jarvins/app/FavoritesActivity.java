package com.jarvins.app;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Escolha das músicas favoritas (tocam quando a IA é acordada). */
public class FavoritesActivity extends Activity {
    private final List<MusicPlayer.Track> all = new ArrayList<>();
    private final List<MusicPlayer.Track> shown = new ArrayList<>();
    private Set<Long> fav = new HashSet<>();
    private BaseAdapter adapter;
    private TextView info;
    private EditText search;
    private int filter = 0;   // 0 todas, 1 favoritas, 2 normais
    private final TextView[] chips = new TextView[3];

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(0xFF040A1A);
        col.setPadding(dp(16), dp(24), dp(16), dp(8));

        TextView t = new TextView(this);
        t.setText("Biblioteca de músicas");
        t.setTextSize(22);
        t.setTextColor(0xFFB8F3FF);
        col.addView(t);

        info = new TextView(this);
        info.setTextColor(0x99B8F3FF);
        info.setTextSize(13);
        col.addView(info);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {"Todas", "★ Favoritas", "Normais"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView c = new TextView(this);
            c.setText(names[i]);
            c.setTextSize(14);
            c.setTextColor(0xFFB8F3FF);
            c.setGravity(Gravity.CENTER);
            c.setPadding(dp(8), dp(8), dp(8), dp(8));
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    filter = idx;
                    applyFilter();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(2), dp(8), dp(2), dp(4));
            tabs.addView(c, lp);
            chips[i] = c;
        }
        col.addView(tabs);

        search = new EditText(this);
        search.setHint("Buscar música ou artista");
        search.setHintTextColor(0x66FFFFFF);
        search.setTextColor(0xFFFFFFFF);
        search.setSingleLine(true);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void afterTextChanged(Editable s) { applyFilter(); }
        });
        col.addView(search);

        ListView lv = new ListView(this);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return shown.get(i).id; }
            @Override public View getView(int i, View v, ViewGroup p) {
                CheckBox cb = (v instanceof CheckBox) ? (CheckBox) v : new CheckBox(FavoritesActivity.this);
                final MusicPlayer.Track tr = shown.get(i);
                cb.setOnClickListener(null);
                cb.setTextColor(0xFFFFFFFF);
                cb.setText(tr.title + (tr.artist.isEmpty() ? "" : "  —  " + tr.artist));
                cb.setChecked(fav.contains(tr.id));
                cb.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View view) {
                        if (((CheckBox) view).isChecked()) fav.add(tr.id);
                        else fav.remove(tr.id);
                        updateInfo();
                    }
                });
                return cb;
            }
        };
        lv.setAdapter(adapter);
        col.addView(lv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(col);

        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 1);
        } else {
            load();
        }
    }

    @Override
    public void onRequestPermissionsResult(int rc, String[] p, int[] r) {
        super.onRequestPermissionsResult(rc, p, r);
        load();
    }

    private void load() {
        new Thread(new Runnable() {
            @Override public void run() {
                final List<MusicPlayer.Track> lib = MusicPlayer.get(FavoritesActivity.this).library(true);
                final Set<Long> f = MusicPlayer.get(FavoritesActivity.this).favoriteIds();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        all.clear();
                        all.addAll(lib);
                        fav = f;
                        applyFilter();
                    }
                });
            }
        }).start();
    }

    private void applyFilter() {
        String q = Text.norm(search.getText().toString());
        shown.clear();
        for (MusicPlayer.Track t : all) {
            boolean isFav = fav.contains(t.id);
            if (filter == 1 && !isFav) continue;
            if (filter == 2 && isFav) continue;
            if (q.isEmpty() || t.norm.contains(q)) shown.add(t);
        }
        for (int i = 0; i < 3; i++) {
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(16));
            g.setColor(i == filter ? 0x66104A8A : 0x22104A8A);
            g.setStroke(dp(1), i == filter ? 0xFF2FB8FF : 0x552FB8FF);
            chips[i].setBackground(g);
        }
        adapter.notifyDataSetChanged();
        updateInfo();
    }

    private void updateInfo() {
        info.setText(all.isEmpty() ? "Nenhuma música encontrada (confira a permissão de arquivos)."
                : fav.size() + " favorita(s) e " + (all.size() - fav.size()) + " normal(is). As favoritas tocam quando eu acordo e no “bom dia”; "
                + "as normais são as outras. Diga “toca as favoritas” ou “toca as normais”.");
    }

    @Override
    protected void onPause() {
        super.onPause();
        MusicPlayer.get(this).saveFavorites(fav);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
