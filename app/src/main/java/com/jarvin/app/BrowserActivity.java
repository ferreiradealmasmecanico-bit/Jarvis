package com.jarvin.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/** Navegador interno: abre os links da pesquisa dentro do app. Sem acesso root nem ponte JS. */
public class BrowserActivity extends Activity {
    private WebView web;
    private TextView titulo;
    private ProgressBar barra;

    private TextView botao(String t, int dp) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextColor(Color.parseColor("#4FC3F7"));
        v.setTextSize(22);
        v.setGravity(Gravity.CENTER);
        int w = (int) (dp * getResources().getDisplayMetrics().density);
        v.setLayoutParams(new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT));
        return v;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Color.parseColor("#050A14"));
        getWindow().setNavigationBarColor(Color.parseColor("#050A14"));
        final String url = getIntent().getStringExtra("url");
        float d = getResources().getDisplayMetrics().density;

        LinearLayout raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setBackgroundColor(Color.parseColor("#050A14"));

        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setBackgroundColor(Color.parseColor("#07121F"));
        topo.setGravity(Gravity.CENTER_VERTICAL);
        topo.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (52 * d)));

        TextView fechar = botao("✕", 52);
        fechar.setOnClickListener(v -> finish());
        TextView voltar = botao("←", 48);
        voltar.setOnClickListener(v -> { if (web.canGoBack()) web.goBack(); else finish(); });
        titulo = new TextView(this);
        titulo.setTextColor(Color.WHITE);
        titulo.setTextSize(14);
        titulo.setSingleLine(true);
        titulo.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titulo.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView externo = botao("↗", 48);
        externo.setOnClickListener(v -> {
            String u = web.getUrl() != null ? web.getUrl() : url;
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u))); } catch (Exception ignored) { }
        });
        topo.addView(fechar);
        topo.addView(voltar);
        topo.addView(titulo);
        topo.addView(externo);

        barra = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barra.setMax(100);
        barra.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (3 * d)));

        web = new WebView(this);
        web.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView v, int p) {
                barra.setProgress(p);
                barra.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
            }
            @Override public void onReceivedTitle(WebView v, String t) { titulo.setText(t); }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                return !(u.startsWith("http://") || u.startsWith("https://")); // ignora intent:, market: etc.
            }
            @Override public void onPageStarted(WebView v, String u, Bitmap f) {
                titulo.setText(Uri.parse(u).getHost());
            }
        });

        raiz.addView(topo);
        raiz.addView(barra);
        raiz.addView(web);
        setContentView(raiz);
        if (url != null) web.loadUrl(url);
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else finish();
    }

    @Override
    protected void onDestroy() {
        if (web != null) { web.stopLoading(); web.destroy(); }
        super.onDestroy();
    }
}
