package com.jarvins.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.hardware.biometrics.BiometricManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.LinkedHashMap;
import java.util.Map;

public class SettingsActivity extends Activity {
    private final Map<String, EditText> fields = new LinkedHashMap<>();
    private CheckBox cbGoogle;
    private CheckBox cbWake;
    private LinearLayout col;
    private final Map<String, CheckBox> checks = new LinkedHashMap<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView live;
    private ProgressBar liveBar;
    private final Runnable liveTick = new Runnable() {
        @Override public void run() {
            updateLive();
            ui.postDelayed(this, 200);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF040A1A);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(28), dp(20), dp(40));
        sv.addView(col, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(sv);

        title("Configurações");

        section("IA (servidor compatível com /v1/chat/completions)");
        field("Endereço do servidor", "server", "", false);
        field("Chave da API (opcional)", "key", "", true);
        field("Modelo", "model", "", false);

        section("Voz da IA (ElevenLabs)");
        hint("Coloque a chave e o ID da voz \"Jarvis (UCM)\". Sem isso (ou sem internet), uso a voz em português do Android.");
        field("Chave do ElevenLabs", "eleven_key", "", true);
        field("ID da voz", "eleven_voice", "", false);
        field("Modelo da voz (eleven_flash_v2_5 = o mais rápido)", "eleven_model", "eleven_flash_v2_5", false);

        section("Resumo do \"bom dia\"");
        field("Sua cidade (para o clima)", "cidade", "", false);
        field("Feed de notícias (RSS, opcional)", "feed", "", false);

        section("Acordar a IA");
        field("Palavras (separadas por vírgula)", "wake_words", "jarvin,jarvis,batom", false);
        cbGoogle = check("Entender comandos pelo reconhecimento do Google (mais preciso, precisa de internet)", "use_google", true);
        cbWake = check("Abrir a tela da bolha quando acordar (se a bolha sobre outros apps estiver desligada)", "open_on_wake", true);
        check("Entender o comando na mesma frase (“Jarvin, toca música”) — mais rápido", "fast_cmd", true);

        section("Palmas (o Jarvins ouve o SOM das palmas)");
        hint("Bata as palmas perto do celular. Se não acordar, aumente a sensibilidade; se acordar sozinho, diminua.");
        field("Sensibilidade das palmas (1 a 10)", "clap_sens", "7", false);
        field("Quantas palmas seguidas (1 a 3)", "clap_count", "2", false);

        section("Teste de audição (ao vivo)");
        hint("Fale “Jarvin” ou bata palmas e veja se ele percebe. Precisa estar com a escuta ligada.");
        liveBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        liveBar.setMax(100);
        col.addView(liveBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)));
        live = new TextView(this);
        live.setTextSize(13);
        live.setTextColor(0xFFB8F3FF);
        live.setPadding(0, dp(6), 0, 0);
        col.addView(live);
        button("Zerar contadores", new View.OnClickListener() {
            @Override public void onClick(View v) {
                Hub.claps = 0;
                Hub.hits = 0;
                Hub.wakes = 0;
                Hub.heard = "";
            }
        });

        section("Sobre outros apps e mensagens");
        check("Mostrar a bolha do Jarvins sobre os outros apps (WhatsApp, ChatGPT…)", "overlay_on", true);
        check("Falar a resposta também quando eu escrevo", "speak_typed", false);
        check("Avisar em voz alta quando chegar mensagem", "announce_msgs", false);
        check("Ler em voz alta a resposta do ChatGPT", "speak_chatgpt", true);
        button("Permitir “sobre outros apps”", new View.OnClickListener() {
            @Override public void onClick(View v) { grantOverlay(); }
        });
        button("Permitir ler e responder mensagens (notificações)", new View.OnClickListener() {
            @Override public void onClick(View v) { grantNotifications(); }
        });

        section("Músicas");
        button("Escolher músicas favoritas", new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(SettingsActivity.this, FavoritesActivity.class)); }
        });

        section("Acesso ao aparelho");
        button("Conceder acessos (root / módulo)", new View.OnClickListener() {
            @Override public void onClick(View v) { grantAccess(); }
        });
        button("Ligar acessibilidade (enviar WhatsApp sozinho)", new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); } catch (Exception ignored) { }
            }
        });
        button("Cadastrar / trocar o rosto do celular", new View.OnClickListener() {
            @Override public void onClick(View v) { enrollFace(); }
        });

        section("");
        button("Salvar e reiniciar a escuta", new View.OnClickListener() {
            @Override public void onClick(View v) { save(); }
        });
        button("Testar a voz", new View.OnClickListener() {
            @Override public void onClick(View v) {
                save();
                new Thread(new Runnable() {
                    @Override public void run() {
                        Speaker.get(SettingsActivity.this).speak("Olá, eu sou o Jarvins. Esta é a minha voz.");
                    }
                }).start();
            }
        });
    }

    private void save() {
        for (Map.Entry<String, EditText> e : fields.entrySet()) {
            Prefs.putStr(this, e.getKey(), e.getValue().getText().toString().trim());
        }
        for (Map.Entry<String, CheckBox> e : checks.entrySet()) Prefs.putBool(this, e.getKey(), e.getValue().isChecked());
        VoiceService.reload(this);
        Toast.makeText(this, "Salvo", Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        for (Map.Entry<String, EditText> e : fields.entrySet()) {
            Prefs.putStr(this, e.getKey(), e.getValue().getText().toString().trim());
        }
        for (Map.Entry<String, CheckBox> e : checks.entrySet()) Prefs.putBool(this, e.getKey(), e.getValue().isChecked());
        ui.removeCallbacks(liveTick);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(liveTick);
        Overlay.get(this).sync(VoiceService.alive);
    }

    private void updateLive() {
        int pct = (int) Math.min(100.0, Hub.micPeak * 100.0 / 16000.0);
        liveBar.setProgress(pct);
        StringBuilder sb = new StringBuilder();
        if (!VoiceService.alive) sb.append("⚠ A escuta está desligada. Abra o Jarvins e entre com o rosto/PIN.\n");
        if (Hub.micSilent) sb.append("⚠ O microfone está mudo. Abra o Jarvins uma vez para reativar a escuta em segundo plano.\n");
        sb.append("Microfone: ").append(Hub.micState).append('\n');
        sb.append("Ele entendeu: ").append(Hub.heard.isEmpty() ? "(nada ainda)" : Hub.heard).append('\n');
        sb.append("Palmas completas: ").append(Hub.claps).append("    Batidas fortes percebidas: ").append(Hub.hits).append('\n');
        sb.append("Vezes que ouviu o nome: ").append(Hub.wakes);
        live.setText(sb.toString());
    }

    private void grantOverlay() {
        if (Overlay.canDraw(this)) {
            Toast.makeText(this, "Já está permitido.", Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                Overlay.grantViaRoot();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (Overlay.canDraw(SettingsActivity.this)) {
                            Toast.makeText(SettingsActivity.this, "Permitido.", Toast.LENGTH_SHORT).show();
                            VoiceService.reload(SettingsActivity.this);
                        } else {
                            try {
                                startActivity(Overlay.permissionIntent(SettingsActivity.this));
                            } catch (Exception ignored) { }
                        }
                    }
                });
            }
        }).start();
    }

    private void grantNotifications() {
        new Thread(new Runnable() {
            @Override public void run() {
                Overlay.grantViaRoot();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (MessageListener.connected) {
                            Toast.makeText(SettingsActivity.this, "Já está permitido.", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        try {
                            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                        } catch (Exception ignored) { }
                    }
                });
            }
        }).start();
    }

    private void grantAccess() {
        Toast.makeText(this, "Pedindo acessos ao módulo…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                final String o = Root.available() ? Root.jarvin("acessos", 90) : null;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        String msg = o == null ? "Sem root: autorize o Jarvins no Magisk."
                                : (o.contains("MODULO_AUSENTE") ? "Módulo Jarvin não encontrado." : "Acessos conferidos pelo módulo.");
                        Toast.makeText(SettingsActivity.this, msg, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    private void enrollFace() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startActivity(new Intent(Settings.ACTION_BIOMETRIC_ENROLL)
                        .putExtra(Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED, BiometricManager.Authenticators.BIOMETRIC_WEAK));
            } else {
                startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
            }
        } catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS)); } catch (Exception ignored) { }
        }
    }

    // ---------- construtores de tela ----------

    private void title(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(24);
        t.setTextColor(0xFFB8F3FF);
        col.addView(t);
    }

    private void section(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(14);
        t.setTextColor(0xFF2FB8FF);
        t.setPadding(0, dp(22), 0, dp(6));
        col.addView(t);
    }

    private void hint(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(0x99B8F3FF);
        col.addView(t);
    }

    private void field(String label, String key, String def, boolean secret) {
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(13);
        l.setTextColor(0xCCB8F3FF);
        l.setPadding(0, dp(8), 0, 0);
        col.addView(l);
        EditText e = new EditText(this);
        e.setText(Prefs.str(this, key, def));
        e.setTextColor(0xFFFFFFFF);
        e.setSingleLine(true);
        e.setInputType(secret ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD) : InputType.TYPE_CLASS_TEXT);
        col.addView(e);
        fields.put(key, e);
    }

    private CheckBox check(String label, String key, boolean def) {
        CheckBox c = new CheckBox(this);
        c.setText(label);
        c.setTextColor(0xFFB8F3FF);
        c.setChecked(Prefs.bool(this, key, def));
        col.addView(c);
        checks.put(key, c);
        return c;
    }

    private void button(String label, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(15);
        t.setTextColor(0xFFB8F3FF);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(0x33104A8A);
        g.setStroke(dp(1), 0xFF2FB8FF);
        t.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        lp.topMargin = dp(10);
        t.setLayoutParams(lp);
        t.setOnClickListener(l);
        col.addView(t);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
