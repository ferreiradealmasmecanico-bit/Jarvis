package com.jarvins.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** Tela principal: a bolha da IA. Entrada protegida por rosto (cadastrado no celular) ou PIN. */
public class MainActivity extends Activity implements ChatLog.Listener {
    private static final int RC_ATTACH = 1;
    private static final int RC_PERM = 2;
    private static final int RC_CRED = 77;
    private static final int RC_ENROLL = 78;

    private static boolean greeted = false;
    private static boolean accessAsked = false;

    private OrbView orb;
    private LinearLayout bar;
    private TextView lockBtn;
    private TextView lockMsg;
    private LinearLayout chatList;
    private ScrollView chatScroll;
    private LinearLayout inputRow;
    private EditText input;
    private boolean unlocked = false;
    private boolean authing = false;
    private long stoppedAt = 0;
    private Uri pendingShare;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        orb = new OrbView(this);
        orb.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (unlocked) VoiceService.listen(MainActivity.this, null);
            }
        });
        root.addView(orb, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        bar.addView(circle("🎤", new View.OnClickListener() {
            @Override public void onClick(View v) { VoiceService.listen(MainActivity.this, null); }
        }));
        bar.addView(circle("📎", new View.OnClickListener() {
            @Override public void onClick(View v) { pickFile(); }
        }));
        bar.addView(circle("♪", new View.OnClickListener() {
            @Override public void onClick(View v) { toggleMusic(); }
        }));
        bar.addView(circle("🔍", new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(MainActivity.this, SearchActivity.class)); }
        }));
        bar.addView(circle("💬", new View.OnClickListener() {
            @Override public void onClick(View v) { openOverlay(); }
        }));
        bar.addView(circle("⚙", new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(MainActivity.this, SettingsActivity.class)); }
        }));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.BOTTOM;
        blp.bottomMargin = dp(36);
        root.addView(bar, blp);

        // ----- conversa por texto: histórico + barra para escrever -----
        chatScroll = new ScrollView(this);
        chatList = new LinearLayout(this);
        chatList.setOrientation(LinearLayout.VERTICAL);
        chatList.setPadding(dp(12), dp(4), dp(12), dp(4));
        chatScroll.addView(chatList, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(170));
        clp.gravity = Gravity.BOTTOM;
        clp.bottomMargin = dp(150);
        root.addView(chatScroll, clp);

        inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        input = new EditText(this);
        input.setHint("Escreva para o Jarvins…");
        input.setHintTextColor(0x66FFFFFF);
        input.setTextColor(0xFFFFFFFF);
        input.setTextSize(15);
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        GradientDrawable ig = new GradientDrawable();
        ig.setCornerRadius(dp(24));
        ig.setColor(0x33104A8A);
        ig.setStroke(dp(2), 0xFF2FB8FF);
        input.setBackground(ig);
        input.setPadding(dp(16), 0, dp(16), 0);
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                sendTyped();
                return true;
            }
        });
        inputRow.addView(input, new LinearLayout.LayoutParams(0, dp(48), 1f));
        TextView sendBtn = circle("➤", new View.OnClickListener() {
            @Override public void onClick(View v) { sendTyped(); }
        });
        inputRow.addView(sendBtn);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        ilp.gravity = Gravity.BOTTOM;
        ilp.bottomMargin = dp(94);
        ilp.leftMargin = dp(12);
        ilp.rightMargin = dp(6);
        root.addView(inputRow, ilp);

        lockBtn = new TextView(this);
        lockBtn.setText("🔒  Entrar com rosto ou PIN");
        lockBtn.setTextSize(17);
        lockBtn.setTextColor(0xFFB8F3FF);
        lockBtn.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(32));
        g.setColor(0x33104A8A);
        g.setStroke(dp(2), 0xFF2FB8FF);
        lockBtn.setBackground(g);
        lockBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { authenticate(); }
        });
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(dp(300), dp(64));
        llp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        llp.bottomMargin = dp(36);
        root.addView(lockBtn, llp);

        lockMsg = new TextView(this);
        lockMsg.setTextColor(0xAAB8F3FF);
        lockMsg.setTextSize(13);
        lockMsg.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.gravity = Gravity.BOTTOM;
        mlp.bottomMargin = dp(110);
        root.addView(lockMsg, mlp);

        setContentView(root);
        updateUi();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handleIntent(i);
    }

    @Override
    protected void onStart() {
        super.onStart();
        Hub.uiVisible = true;
        if (unlocked && stoppedAt > 0 && System.currentTimeMillis() - stoppedAt > 60000) unlocked = false;
        updateUi();
        ChatLog.addListener(this);
        renderChat();
        if (unlocked) startVoice();   // reabre o serviço com o app visível: devolve o acesso ao microfone em segundo plano
        boolean fromWake = getIntent() != null && getIntent().getBooleanExtra("wake", false);
        if (getIntent() != null) getIntent().removeExtra("wake");
        if (!unlocked && !fromWake) authenticate();
    }

    @Override
    protected void onStop() {
        super.onStop();
        ChatLog.removeListener(this);
        Hub.uiVisible = false;
        stoppedAt = System.currentTimeMillis();
    }

    // ---------- login ----------

    private void authenticate() {
        if (authing || unlocked) return;
        if (Build.VERSION.SDK_INT < 30) {
            legacyCredential();
            return;
        }
        BiometricManager bm = getSystemService(BiometricManager.class);
        if (bm == null) {
            legacyCredential();
            return;
        }
        final int weak = BiometricManager.Authenticators.BIOMETRIC_WEAK;
        final int both = weak | BiometricManager.Authenticators.DEVICE_CREDENTIAL;

        if (!Prefs.bool(this, "face_offered", false)
                && bm.canAuthenticate(weak) == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED) {
            Prefs.putBool(this, "face_offered", true);
            new AlertDialog.Builder(this)
                    .setTitle("Cadastrar seu rosto")
                    .setMessage("Para entrar no Jarvins com o rosto, cadastre-o agora nas configurações do celular. "
                            + "Se preferir, entre só com o PIN.")
                    .setCancelable(false)
                    .setPositiveButton("Cadastrar rosto", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int w) {
                            enrollFace();
                        }
                    })
                    .setNegativeButton("Usar PIN", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int w) {
                            authenticate();
                        }
                    }).show();
            return;
        }
        if (bm.canAuthenticate(both) != BiometricManager.BIOMETRIC_SUCCESS) {
            legacyCredential();
            return;
        }
        authing = true;
        BiometricPrompt.Builder b = new BiometricPrompt.Builder(this)
                .setTitle("Jarvins")
                .setSubtitle("Olhe para a tela. Se não der, use o PIN do celular.")
                .setAllowedAuthenticators(both);
        b.build().authenticate(new CancellationSignal(), getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                authing = false;
                onUnlocked();
            }
            @Override public void onAuthenticationError(int code, CharSequence msg) {
                authing = false;
                lockMsg.setText(msg == null ? "" : msg.toString());
            }
            @Override public void onAuthenticationFailed() { }
        });
    }

    private void enrollFace() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Intent i = new Intent(Settings.ACTION_BIOMETRIC_ENROLL)
                        .putExtra(Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED, BiometricManager.Authenticators.BIOMETRIC_WEAK);
                startActivityForResult(i, RC_ENROLL);
                return;
            } catch (Exception ignored) { }
        }
        try {
            startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
        } catch (Exception ignored) { }
    }

    private void legacyCredential() {
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (km == null || !km.isDeviceSecure()) {
            lockMsg.setText("Defina um PIN ou rosto nas configurações do celular para proteger o Jarvins.");
            return;
        }
        Intent i = km.createConfirmDeviceCredentialIntent("Jarvins", "Digite o PIN do celular");
        if (i != null) {
            authing = true;
            startActivityForResult(i, RC_CRED);
        }
    }

    private void onUnlocked() {
        unlocked = true;
        lockMsg.setText("");
        updateUi();
        ensurePermissions();
        new Thread(new Runnable() {
            @Override public void run() {
                AppIndex.exportForModule(MainActivity.this);
                if (!accessAsked) {
                    accessAsked = true;
                    if (Root.available()) {
                        Overlay.grantViaRoot();
                        Root.jarvin("acessos", 90);
                        if (Overlay.canDraw(MainActivity.this)) VoiceService.reload(MainActivity.this);
                    }
                }
            }
        }).start();
        if (!greeted) {
            greeted = true;
            new Thread(new Runnable() {
                @Override public void run() {
                    int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
                    String g = h < 12 ? "Bom dia" : (h < 18 ? "Boa tarde" : "Boa noite");
                    Speaker.get(MainActivity.this).speak(g + ". Jarvins online e pronto.");
                }
            }).start();
        }
        askOverlayOnce();
        if (pendingShare != null) {
            Uri u = pendingShare;
            pendingShare = null;
            attach(u);
        }
    }

    // ---------- permissões ----------

    private void ensurePermissions() {
        String[] all = {Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.READ_CONTACTS, Manifest.permission.SEND_SMS, Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_CALENDAR, Manifest.permission.ACCESS_COARSE_LOCATION};
        List<String> need = new ArrayList<>();
        for (String p : all) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        }
        if (need.isEmpty()) startVoice();
        else requestPermissions(need.toArray(new String[0]), RC_PERM);
    }

    @Override
    public void onRequestPermissionsResult(int rc, String[] perms, int[] res) {
        super.onRequestPermissionsResult(rc, perms, res);
        if (rc == RC_PERM) startVoice();
    }

    private void startVoice() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            VoiceService.start(this);
        } else {
            lockMsg.setText("Sem permissão de microfone, o Jarvins não consegue ouvir.");
        }
    }

    // ---------- anexos e música ----------

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "application/pdf", "text/*",
                "application/json", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"});
        startActivityForResult(i, RC_ATTACH);
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) {
                if (unlocked) attach(u);
                else pendingShare = u;
            }
        }
    }

    private void attach(final Uri uri) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Attachment a = Attachment.load(MainActivity.this, uri);
                    Brain.get(MainActivity.this).setPending(a);
                    String que = a.kind.equals("imagem") ? "a imagem" : (a.kind.equals("PDF") ? "o PDF" : "o documento");
                    VoiceService.listen(MainActivity.this, "Recebi " + que + ". O que você quer saber sobre ele?");
                } catch (Exception e) {
                    Speaker.get(MainActivity.this).speak("Não consegui abrir esse arquivo.");
                }
            }
        }).start();
    }

    private void toggleMusic() {
        new Thread(new Runnable() {
            @Override public void run() {
                MusicPlayer mu = MusicPlayer.get(MainActivity.this);
                if (mu.isPlaying()) {
                    mu.pause();
                } else if (mu.hasQueue()) {
                    mu.resume();
                } else if (!mu.playFavorites(true)) {
                    Speaker.get(MainActivity.this).speak("Você ainda não escolheu músicas favoritas. Abra as configurações para escolher.");
                }
            }
        }).start();
    }

    @Override
    protected void onActivityResult(int rc, int res, Intent data) {
        super.onActivityResult(rc, res, data);
        if (rc == RC_ATTACH && res == RESULT_OK && data != null && data.getData() != null) {
            attach(data.getData());
        } else if (rc == RC_CRED) {
            authing = false;
            if (res == RESULT_OK) onUnlocked();
            else lockMsg.setText("Entrada cancelada.");
        } else if (rc == RC_ENROLL) {
            authenticate();
        }
    }

    // ---------- conversa por texto ----------

    private void sendTyped() {
        String t = input.getText().toString().trim();
        if (t.isEmpty() || !unlocked) return;
        input.setText("");
        Assistant.ask(this, t, Prefs.bool(this, "speak_typed", false));
    }

    @Override
    public void onChanged(ChatLog.Msg m, boolean added) {
        runOnUiThread(new Runnable() {
            @Override public void run() { renderChat(); }
        });
    }

    private void renderChat() {
        if (chatList == null) return;
        chatList.removeAllViews();
        List<ChatLog.Msg> all = ChatLog.snapshot();
        for (int i = Math.max(0, all.size() - 8); i < all.size(); i++) {
            ChatLog.Msg m = all.get(i);
            TextView t = new TextView(this);
            t.setText(m.text);
            t.setTextSize(14);
            t.setMaxWidth(dp(300));
            t.setPadding(dp(10), dp(6), dp(10), dp(6));
            boolean user = m.role.equals("user");
            t.setTextColor(user ? 0xFFFFFFFF : 0xFFDDF6FF);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(14));
            g.setColor(user ? 0xFF1B5FA8 : m.role.equals("info") ? 0x22104A8A : 0xCC0E2A4D);
            t.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = user ? Gravity.END : Gravity.START;
            lp.setMargins(0, dp(3), 0, dp(3));
            chatList.addView(t, lp);
        }
        chatScroll.post(new Runnable() {
            @Override public void run() { chatScroll.fullScroll(View.FOCUS_DOWN); }
        });
    }

    // ---------- bolha sobre outros apps ----------

    private void openOverlay() {
        if (!Overlay.canDraw(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("Jarvins sobre outros apps")
                    .setMessage("Para o Jarvins ficar por cima do WhatsApp, do ChatGPT e de outros apps, permita “Exibir sobre outros apps”.")
                    .setPositiveButton("Permitir", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int w) {
                            try {
                                startActivity(Overlay.permissionIntent(MainActivity.this));
                            } catch (Exception ignored) { }
                        }
                    })
                    .setNegativeButton("Agora não", null).show();
            return;
        }
        Prefs.putBool(this, "overlay_on", true);
        VoiceService.reload(this);
        Toast.makeText(this, "A bolha do Jarvins fica sobre os outros apps. Toque nela para escrever.", Toast.LENGTH_LONG).show();
        moveTaskToBack(true);
    }

    private void askOverlayOnce() {
        if (Overlay.canDraw(this) || Prefs.bool(this, "overlay_asked", false) || Root.available()) return;
        Prefs.putBool(this, "overlay_asked", true);
        openOverlay();
    }

    // ---------- visual ----------

    private void updateUi() {
        chatScroll.setVisibility(unlocked ? View.VISIBLE : View.GONE);
        inputRow.setVisibility(unlocked ? View.VISIBLE : View.GONE);
        bar.setVisibility(unlocked ? View.VISIBLE : View.GONE);
        lockBtn.setVisibility(unlocked ? View.GONE : View.VISIBLE);
        if (unlocked) lockMsg.setText("");
    }

    private TextView circle(String label, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(19);
        t.setTextColor(0xFFB8F3FF);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0x33104A8A);
        g.setStroke(dp(2), 0xFF2FB8FF);
        t.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48));
        lp.setMargins(dp(5), 0, dp(5), 0);
        t.setLayoutParams(lp);
        t.setOnClickListener(l);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
