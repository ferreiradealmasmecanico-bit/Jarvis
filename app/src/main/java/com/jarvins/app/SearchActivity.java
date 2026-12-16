package com.jarvins.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Modo pesquisa em tela cheia: texto, sites, imagens e vídeos. */
public class SearchActivity extends Activity {
    private EditText box;
    private ScrollView scroll;
    private LinearLayout holder;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(0xFF040A1A);
        col.setPadding(dp(14), dp(24), dp(14), dp(8));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        box = new EditText(this);
        box.setHint("Pesquisar…");
        box.setHintTextColor(0x66FFFFFF);
        box.setTextColor(0xFFFFFFFF);
        box.setSingleLine(true);
        box.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        box.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, KeyEvent e) {
                go(box.getText().toString(), "all");
                return true;
            }
        });
        top.addView(box, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView go = new TextView(this);
        go.setText("🔍");
        go.setTextSize(22);
        go.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0x33104A8A);
        g.setStroke(dp(2), 0xFF2FB8FF);
        go.setBackground(g);
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { go(box.getText().toString(), "all"); }
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(48), dp(48));
        glp.leftMargin = dp(8);
        top.addView(go, glp);
        col.addView(top);

        scroll = new ScrollView(this);
        holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        holder.setPadding(0, dp(10), 0, dp(30));
        scroll.addView(holder, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(col);
        handle(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handle(i);
    }

    @Override
    protected void onStart() {
        super.onStart();
        Hub.uiVisible = true;
    }

    @Override
    protected void onStop() {
        super.onStop();
        Hub.uiVisible = false;
    }

    private void handle(Intent i) {
        String q = i == null ? null : i.getStringExtra("q");
        String tab = i == null ? null : i.getStringExtra("tab");
        if (q != null && !q.trim().isEmpty()) {
            box.setText(q);
            go(q, tab == null ? "all" : tab);
        } else {
            box.requestFocus();
            InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (im != null) im.showSoftInput(box, 0);
        }
    }

    private void go(String q, String tab) {
        if (q == null || q.trim().isEmpty()) return;
        InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(box.getWindowToken(), 0);
        Search.Result r = Search.start(this, q.trim());
        holder.removeAllViews();
        holder.addView(new SearchCard(this, r, tab, new SearchCard.Callback() {
            @Override public void openUrl(String url, String title) { Surface.openUrl(SearchActivity.this, url, title); }
            @Override public void openVideo(String id) { Surface.openVideo(SearchActivity.this, id); }
        }));
        scroll.scrollTo(0, 0);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
