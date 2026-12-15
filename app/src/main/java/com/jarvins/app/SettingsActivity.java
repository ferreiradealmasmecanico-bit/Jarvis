package com.jarvins.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.hardware.biometrics.BiometricManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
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

        section("Resumo do \"bom dia\"");
        field("Sua cidade (para o clima)", "cidade", "", false);
        field("Feed de notícias (RSS, opcional)", "feed", "", false);

        section("Acordar a IA");
        field("Palavras (separadas por vírgula)", "wake_words", "jarvin,jarvis,batom", false);
        field("Força da palma (maior = exige palma mais forte)", "clap_thr", "6000", false);
        cbGoogle = check("Entender comandos pelo reconhecimento do Google (mais preciso, precisa de internet)", "use_google", true);
        cbWake = check("Abrir a tela da bolha quando acordar", "open_on_wake", true);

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
        Prefs.putBool(this, "use_google", cbGoogle.isChecked());
        Prefs.putBool(this, "open_on_wake", cbWake.isChecked());
        VoiceService.reload(this);
        Toast.makeText(this, "Salvo", Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        for (Map.Entry<String, EditText> e : fields.entrySet()) {
            Prefs.putStr(this, e.getKey(), e.getValue().getText().toString().trim());
        }
        Prefs.putBool(this, "use_google", cbGoogle.isChecked());
        Prefs.putBool(this, "open_on_wake", cbWake.isChecked());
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
