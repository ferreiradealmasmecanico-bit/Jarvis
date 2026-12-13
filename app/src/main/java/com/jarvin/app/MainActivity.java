package com.jarvin.app;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.util.Base64;
import android.view.View;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.JavascriptInterface;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

public class MainActivity extends Activity {
    private WebView web;
    private static final int REQ_VOZ = 77;
    private final AtomicReference<Process> atual = new AtomicReference<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Color.parseColor("#050A14"));
        getWindow().setNavigationBarColor(Color.parseColor("#050A14"));
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#050A14"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);          // assets continuam funcionando
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                // a tela principal (com acesso root) NUNCA carrega sites: links vão para o navegador interno
                String u = r.getUrl().toString();
                if (!u.startsWith("file:///android_asset/")) abrirNavegador(u);
                return true;
            }
        });
        web.addJavascriptInterface(new Ponte(), "Jarvin");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
    }

    private void abrirNavegador(String u) {
        if (u == null) return;
        if (!(u.startsWith("http://") || u.startsWith("https://"))) return;
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra("url", u);
        startActivity(i);
    }

    private static String b64(String t) {
        return Base64.encodeToString(t.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    private void js(final String code) {
        runOnUiThread(() -> web.evaluateJavascript(code, null));
    }

    private static String aspas(String t) { // protege o texto para o shell: 'texto'
        return "'" + t.replace("'", "'\\''") + "'";
    }

    public class Ponte {
        @JavascriptInterface
        public void abrirLink(String url) { runOnUiThread(() -> abrirNavegador(url)); }

        @JavascriptInterface
        public void copiar(String texto) {
            runOnUiThread(() -> {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Jarvis", texto));
                Toast.makeText(MainActivity.this, "Copiado", Toast.LENGTH_SHORT).show();
            });
        }

        @JavascriptInterface
        public void voz() {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR");
                    i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Fale o comando");
                    startActivityForResult(i, REQ_VOZ);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Reconhecimento de voz indisponível", Toast.LENGTH_LONG).show();
                }
            });
        }

        /** Verifica root e módulo; responde via onStatus(root, modulo). */
        @JavascriptInterface
        public void status() {
            new Thread(() -> {
                boolean root = false, modulo = false;
                try {
                    Process p = new ProcessBuilder("su").redirectErrorStream(true).start();
                    OutputStream o = p.getOutputStream();
                    o.write("id -u; [ -x /system/bin/jarvin ] || [ -f /data/adb/modules/jarvin/system/bin/jarvin ] && echo MODULO_OK; exit\n".getBytes());
                    o.flush();
                    BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
                    String l;
                    while ((l = r.readLine()) != null) {
                        if (l.trim().equals("0")) root = true;
                        if (l.contains("MODULO_OK")) modulo = true;
                    }
                    p.waitFor();
                } catch (Exception ignored) { }
                js("onStatus(" + root + "," + modulo + ")");
            }).start();
        }

        /** Executa: jarvin -y '<texto>' como root e envia a saída aos poucos. */
        @JavascriptInterface
        public void executar(final String id, final String texto) {
            new Thread(() -> {
                int code = -1;
                try {
                    Process p = new ProcessBuilder("su").redirectErrorStream(true).start();
                    atual.set(p);
                    OutputStream o = p.getOutputStream();
                    String cmd = "J=/system/bin/jarvin; [ -x $J ] || J=/data/adb/modules/jarvin/system/bin/jarvin; "
                            + "$J -y " + aspas(texto) + " 2>&1 </dev/null; exit\n";
                    o.write(cmd.getBytes(StandardCharsets.UTF_8));
                    o.flush();
                    BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
                    String l;
                    while ((l = r.readLine()) != null) {
                        js("onSaida('" + id + "','" + b64(l + "\n") + "')");
                    }
                    code = p.waitFor();
                } catch (Exception e) {
                    js("onSaida('" + id + "','" + b64("Não consegui executar como root: " + e.getMessage() + "\n") + "')");
                }
                atual.set(null);
                js("onFim('" + id + "'," + code + ")");
            }).start();
        }

        @JavascriptInterface
        public void parar() {
            Process p = atual.get();
            if (p != null) p.destroy();
        }

        /** Lista os apps com ícone de abrir: [{n:nome,p:pacote}] */
        @JavascriptInterface
        public String apps() {
            PackageManager pm = getPackageManager();
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> l = pm.queryIntentActivities(i, 0);
            List<String[]> out = new ArrayList<>();
            for (ResolveInfo ri : l) {
                out.add(new String[]{ri.loadLabel(pm).toString(), ri.activityInfo.packageName});
            }
            Collections.sort(out, (a, c) -> a[0].compareToIgnoreCase(c[0]));
            StringBuilder sb = new StringBuilder("[");
            for (int k = 0; k < out.size(); k++) {
                if (k > 0) sb.append(',');
                sb.append("{\"n\":").append(jsonStr(out.get(k)[0])).append(",\"p\":").append(jsonStr(out.get(k)[1])).append('}');
            }
            return sb.append(']').toString();
        }

        @JavascriptInterface
        public void abrirApp(String pacote) {
            runOnUiThread(() -> {
                Intent i = getPackageManager().getLaunchIntentForPackage(pacote);
                if (i != null) startActivity(i);
                else Toast.makeText(MainActivity.this, "Não consegui abrir", Toast.LENGTH_SHORT).show();
            });
        }
    }

    private static String jsonStr(String t) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : t.toCharArray()) {
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                default: if (c < 0x20) sb.append(' '); else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_VOZ && res == RESULT_OK && data != null) {
            ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (r != null && !r.isEmpty()) js("onVoz('" + b64(r.get(0)) + "')");
        }
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("(typeof voltar==='function')?voltar():false", value -> {
            if (!"true".equals(value)) finish();
        });
    }
}
