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
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** Tela principal: a bolha da IA. Entrada protegida por rosto (cadastrado no celular) ou PIN. */
public class MainActivity extends Activity {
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
        bar.addView(circle("⚙", new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(MainActivity.this, SettingsActivity.class)); }
        }));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.BOTTOM;
        blp.bottomMargin = dp(36);
        root.addView(bar, blp);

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
        boolean fromWake = getIntent() != null && getIntent().getBooleanExtra("wake", false);
        if (getIntent() != null) getIntent().removeExtra("wake");
        if (!unlocked && !fromWake) authenticate();
    }

    @Override
    protected void onStop() {
        super.onStop();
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
                    if (Root.available()) Root.jarvin("acessos", 90);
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

    // ---------- visual ----------

    private void updateUi() {
        bar.setVisibility(unlocked ? View.VISIBLE : View.GONE);
        lockBtn.setVisibility(unlocked ? View.GONE : View.VISIBLE);
        if (unlocked) lockMsg.setText("");
    }

    private TextView circle(String label, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(22);
        t.setTextColor(0xFFB8F3FF);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0x33104A8A);
        g.setStroke(dp(2), 0xFF2FB8FF);
        t.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(64), dp(64));
        lp.setMargins(dp(10), 0, dp(10), 0);
        t.setLayoutParams(lp);
        t.setOnClickListener(l);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
