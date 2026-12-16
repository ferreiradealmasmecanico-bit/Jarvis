package com.jarvins.app;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashMap;
import java.util.Map;

/**
 * O Jarvins "por cima" de outros apps: uma bolha que se arrasta e, ao tocar, abre um painel com
 * barra para escrever (Jarvins, ChatGPT, WhatsApp ou pesquisa), mensagens recebidas com botão de responder
 * e os resultados da pesquisa. Precisa da permissão "Exibir sobre outros apps".
 */
final class Overlay implements ChatLog.Listener, Inbox.Listener {
    private static Overlay inst;

    static synchronized Overlay get(Context c) {
        if (inst == null) inst = new Overlay(c.getApplicationContext());
        return inst;
    }

    static boolean canDraw(Context c) {
        try {
            return Settings.canDrawOverlays(c);
        } catch (Exception e) {
            return false;
        }
    }

    /** Com root, concede "sobre outros apps" e "acesso às notificações" sem precisar mexer nas configurações. */
    static void grantViaRoot() {
        if (!Root.available()) return;
        Root.run("appops set com.jarvins.app SYSTEM_ALERT_WINDOW allow; "
                + "cmd notification allow_listener com.jarvins.app/com.jarvins.app.MessageListener", 20);
    }

    static Intent permissionIntent(Context c) {
        return new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.getPackageName()));
    }

    // ---------------------------------------------------------------------

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final WindowManager wm;
    private Bubble bubble;
    private WindowManager.LayoutParams bubbleLp;
    private Panel panel;
    private WindowManager.LayoutParams panelLp;
    private LinearLayout list;
    private ScrollView scroll;
    private EditText input;
    private EditText contactBox;
    private TextView status;
    private TextView replyChip;
    private final TextView[] modeChips = new TextView[4];
    private final Map<ChatLog.Msg, TextView> views = new HashMap<>();
    private volatile boolean panelOn = false;
    private boolean bubbleOn = false;
    private boolean built = false;
    private boolean autoClose = false;
    private int mode = 0;               // 0 Jarvins, 1 ChatGPT, 2 WhatsApp, 3 Pesquisa
    private String replyTo = null;
    private int badge = 0;

    private final Runnable autoHide = new Runnable() {
        @Override public void run() {
            if (autoClose) hidePanel();
        }
    };
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!panelOn) return;
            int s = Hub.state;
            status.setText(s == Hub.LISTENING ? "Ouvindo…" : s == Hub.THINKING ? "Pensando…"
                    : s == Hub.SPEAKING ? "Falando…" : "Pronto");
            main.postDelayed(this, 400);
        }
    };

    private Overlay(Context c) {
        ctx = c;
        wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
    }

    // ---------- ligar / desligar ----------

    /** Chamado pelo serviço de voz: mostra a bolha se estiver ligada nas configurações e houver permissão. */
    void sync(final boolean serviceOn) {
        main.post(new Runnable() {
            @Override public void run() {
                boolean want = serviceOn && Prefs.bool(ctx, "overlay_on", true) && canDraw(ctx);
                if (want && !bubbleOn) {
                    build();
                    addBubble();
                } else if (!want) {
                    removeAll();
                }
            }
        });
    }

    boolean panelVisible() {
        return panelOn;
    }

    void onWake() {
        main.post(new Runnable() {
            @Override public void run() {
                if (!bubbleOn) return;
                autoClose = !panelOn;
                showPanel();
                main.removeCallbacks(autoHide);
            }
        });
    }

    void onIdle() {
        main.post(new Runnable() {
            @Override public void run() {
                if (panelOn && autoClose) {
                    main.removeCallbacks(autoHide);
                    main.postDelayed(autoHide, 12000);
                }
            }
        });
    }

    void addSearch(final String query, final String tab) {
        main.post(new Runnable() {
            @Override public void run() {
                if (!bubbleOn) return;
                autoClose = false;
                main.removeCallbacks(autoHide);
                showPanel();
                Search.Result r = Search.start(ctx, query);
                SearchCard card = new SearchCard(ctx, r, tab, new SearchCard.Callback() {
                    @Override public void openUrl(String url, String title) { Surface.openUrl(ctx, url, title); }
                    @Override public void openVideo(String id) { Surface.openVideo(ctx, id); }
                });
                GradientDrawable g = new GradientDrawable();
                g.setCornerRadius(dp(14));
                g.setColor(0x33104A8A);
                g.setStroke(dp(1), 0x552FB8FF);
                card.setBackground(g);
                card.setPadding(dp(10), dp(10), dp(10), dp(10));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, dp(4), 0, dp(4));
                list.addView(card, lp);
                scrollDown();
            }
        });
    }

    // ---------- construção ----------

    private void build() {
        if (built) return;
        built = true;
        bubble = new Bubble(ctx);
        bubbleLp = new WindowManager.LayoutParams(dp(56), dp(56), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        bubbleLp.gravity = Gravity.TOP | Gravity.START;
        bubbleLp.x = Prefs.intv(ctx, "bubble_x", dp(8));
        bubbleLp.y = Prefs.intv(ctx, "bubble_y", dp(180));
        bubble.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private int startX, startY;
            private boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = bubbleLp.x;
                        startY = bubbleLp.y;
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int mx = (int) (e.getRawX() - downX);
                        int my = (int) (e.getRawY() - downY);
                        if (Math.abs(mx) > 12 || Math.abs(my) > 12) moved = true;
                        if (moved) {
                            bubbleLp.x = Math.max(0, startX + mx);
                            bubbleLp.y = Math.max(0, startY + my);
                            try {
                                wm.updateViewLayout(bubble, bubbleLp);
                            } catch (Exception ignored) { }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (!moved) {
                            autoClose = false;
                            showPanel();
                        } else {
                            Prefs.putStr(ctx, "bubble_x", String.valueOf(bubbleLp.x));
                            Prefs.putStr(ctx, "bubble_y", String.valueOf(bubbleLp.y));
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });

        panel = new Panel(ctx);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        bg.setColor(0xF2061630);
        bg.setStroke(dp(2), 0xFF2FB8FF);
        panel.setBackground(bg);

        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("J.A.R.V.I.N.S", 14, 0xFFB8F3FF);
        head.addView(title);
        status = text("Pronto", 12, 0x99B8F3FF);
        status.setPadding(dp(10), 0, 0, 0);
        head.addView(status, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(smallBtn("🎤", new View.OnClickListener() {
            @Override public void onClick(View v) {
                autoClose = false;
                VoiceService.listen(ctx, null);
            }
        }));
        head.addView(smallBtn("⌄", new View.OnClickListener() {
            @Override public void onClick(View v) { hidePanel(); }
        }));
        panel.addView(head);

        LinearLayout modes = new LinearLayout(ctx);
        modes.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {"Jarvins", "ChatGPT", "WhatsApp", "🔍 Pesquisa"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView ch = text(names[i], 12, 0xFFB8F3FF);
            ch.setGravity(Gravity.CENTER);
            ch.setPadding(dp(6), dp(6), dp(6), dp(6));
            ch.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    mode = idx;
                    autoClose = false;
                    refreshModes();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = dp(4);
            modes.addView(ch, lp);
            modeChips[i] = ch;
        }
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(6);
        panel.addView(modes, mlp);

        contactBox = new EditText(ctx);
        contactBox.setHint("Para quem? (nome do contato)");
        contactBox.setHintTextColor(0x66FFFFFF);
        contactBox.setTextColor(0xFFFFFFFF);
        contactBox.setTextSize(14);
        contactBox.setSingleLine(true);
        panel.addView(contactBox);

        scroll = new ScrollView(ctx);
        list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        slp.topMargin = dp(6);
        panel.addView(scroll, slp);

        replyChip = text("", 12, 0xFF7FFFB0);
        replyChip.setPadding(dp(6), dp(4), dp(6), dp(4));
        replyChip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { clearReply(); }
        });
        replyChip.setVisibility(View.GONE);
        panel.addView(replyChip);

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        input = new EditText(ctx);
        input.setHint("Escreva para o Jarvins…");
        input.setHintTextColor(0x66FFFFFF);
        input.setTextColor(0xFFFFFFFF);
        input.setTextSize(15);
        input.setMaxLines(3);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, KeyEvent ev) {
                send();
                return true;
            }
        });
        row.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(smallBtn("➤", new View.OnClickListener() {
            @Override public void onClick(View v) { send(); }
        }));
        panel.addView(row);

        android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int w = Math.min(dm.widthPixels - dp(16), dp(440));
        int h = Math.min(dp(560), (int) (dm.heightPixels * 0.66f));
        panelLp = new WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        panelLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        panelLp.y = dp(8);
        panelLp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;

        for (ChatLog.Msg m : ChatLog.snapshot()) addMsgView(m);
        refreshModes();
        ChatLog.addListener(this);
        Inbox.addListener(this);
    }

    private void addBubble() {
        try {
            wm.addView(bubble, bubbleLp);
            bubbleOn = true;
        } catch (Exception e) {
            bubbleOn = false;
        }
    }

    private void removeAll() {
        try {
            if (panelOn) wm.removeView(panel);
        } catch (Exception ignored) { }
        try {
            if (bubbleOn) wm.removeView(bubble);
        } catch (Exception ignored) { }
        panelOn = false;
        bubbleOn = false;
        main.removeCallbacks(autoHide);
        main.removeCallbacks(tick);
    }

    // ---------- painel ----------

    private void showPanel() {
        if (!bubbleOn || panelOn) return;
        try {
            wm.addView(panel, panelLp);
            panelOn = true;
            bubble.setVisibility(View.GONE);
            badge = 0;
            bubble.setBadge(0);
            main.removeCallbacks(tick);
            main.post(tick);
            scrollDown();
        } catch (Exception e) {
            panelOn = false;
        }
    }

    private void hidePanel() {
        main.removeCallbacks(autoHide);
        main.removeCallbacks(tick);
        if (!panelOn) return;
        try {
            wm.removeView(panel);
        } catch (Exception ignored) { }
        panelOn = false;
        if (bubbleOn) bubble.setVisibility(View.VISIBLE);
    }

    private void refreshModes() {
        for (int i = 0; i < 4; i++) {
            boolean on = i == mode;
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(14));
            g.setColor(on ? 0x66104A8A : 0x22104A8A);
            g.setStroke(dp(1), on ? 0xFF2FB8FF : 0x552FB8FF);
            modeChips[i].setBackground(g);
        }
        contactBox.setVisibility(mode == 2 && replyTo == null ? View.VISIBLE : View.GONE);
        String[] hints = {"Escreva para o Jarvins…", "Mensagem para o ChatGPT…", "Mensagem do WhatsApp…", "O que pesquisar?"};
        input.setHint(replyTo != null ? "Sua resposta…" : hints[mode]);
    }

    private void setReply(String who) {
        replyTo = who;
        replyChip.setText("Respondendo a " + who + "  (toque para cancelar)");
        replyChip.setVisibility(View.VISIBLE);
        refreshModes();
        input.requestFocus();
    }

    private void clearReply() {
        replyTo = null;
        replyChip.setVisibility(View.GONE);
        refreshModes();
    }

    private void send() {
        final String t = input.getText().toString().trim();
        if (t.isEmpty()) return;
        autoClose = false;
        main.removeCallbacks(autoHide);
        boolean speak = Prefs.bool(ctx, "speak_typed", false);
        if (replyTo != null) {
            input.setText("");
            Assistant.replyTo(ctx, replyTo, t);
            clearReply();
            return;
        }
        switch (mode) {
            case 1:
                input.setText("");
                Assistant.toChatGpt(ctx, t, speak);
                hidePanel();
                break;
            case 2: {
                final String who = contactBox.getText().toString().trim();
                if (who.isEmpty()) {
                    Toast.makeText(ctx, "Digite para quem é a mensagem", Toast.LENGTH_SHORT).show();
                    return;
                }
                input.setText("");
                Assistant.background(new Runnable() {
                    @Override public void run() {
                        ChatLog.add("user", "WhatsApp → " + who + ": " + t);
                        ChatLog.add("info", Messenger.send(ctx, who, t, "whatsapp"));
                    }
                });
                hidePanel();
                break;
            }
            case 3:
                input.setText("");
                ChatLog.add("user", "🔍 " + t);
                addSearch(t, "all");
                break;
            default:
                input.setText("");
                Assistant.ask(ctx, t, speak);
        }
    }

    // ---------- mensagens ----------

    @Override
    public void onChanged(final ChatLog.Msg m, final boolean added) {
        main.post(new Runnable() {
            @Override public void run() {
                if (!built) return;
                if (added) {
                    addMsgView(m);
                } else {
                    TextView t = views.get(m);
                    if (t != null) t.setText(m.text);
                }
                scrollDown();
                if (!panelOn && bubbleOn && !added && m.role.equals("bot") && !m.text.equals("…")) {
                    badge = Math.min(9, badge + 1);
                    bubble.setBadge(badge);
                }
            }
        });
    }

    @Override
    public void onMessage(final Inbox.Msg m, final Inbox.Conv c) {
        main.post(new Runnable() {
            @Override public void run() {
                if (!built || !bubbleOn) return;
                final String who = c.title;
                LinearLayout card = new LinearLayout(ctx);
                card.setOrientation(LinearLayout.VERTICAL);
                GradientDrawable g = new GradientDrawable();
                g.setCornerRadius(dp(14));
                g.setColor(0x3328A060);
                g.setStroke(dp(1), 0x6628A060);
                card.setBackground(g);
                card.setPadding(dp(10), dp(8), dp(10), dp(8));
                boolean group = !m.sender.equals(c.title);
                card.addView(text((group ? m.sender + " em " + c.title : c.title), 12, 0xFF7FFFB0));
                card.addView(text(m.text, 14, 0xFFFFFFFF));
                LinearLayout btns = new LinearLayout(ctx);
                btns.setOrientation(LinearLayout.HORIZONTAL);
                btns.addView(chipBtn("Responder", new View.OnClickListener() {
                    @Override public void onClick(View v) { setReply(who); }
                }));
                btns.addView(chipBtn("Ler em voz alta", new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Speaker.get(ctx).enqueue((m.sender.equals(who) ? who : m.sender + " em " + who) + " disse: " + m.text);
                    }
                }));
                btns.addView(chipBtn("Sugerir com IA", new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Assistant.ask(ctx, "responder " + who + " com ia", false);
                    }
                }));
                card.addView(btns);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, dp(4), 0, dp(4));
                list.addView(card, lp);
                scrollDown();
                if (!panelOn) {
                    badge = Math.min(9, badge + 1);
                    bubble.setBadge(badge);
                }
                if (Prefs.bool(ctx, "announce_msgs", false)) {
                    Speaker.get(ctx).enqueue("Mensagem de " + (group ? m.sender : who) + ": " + m.text);
                }
            }
        });
    }

    private void addMsgView(ChatLog.Msg m) {
        TextView t = new TextView(ctx);
        t.setText(m.text);
        t.setTextSize(14);
        t.setMaxWidth(dp(300));
        t.setPadding(dp(10), dp(6), dp(10), dp(6));
        boolean user = m.role.equals("user");
        boolean info = m.role.equals("info");
        t.setTextColor(user ? 0xFFFFFFFF : info ? 0xFF9FD8E8 : 0xFFDDF6FF);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(user ? 0xFF1B5FA8 : info ? 0x22104A8A : 0xFF0E2A4D);
        t.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = user ? Gravity.END : Gravity.START;
        lp.setMargins(0, dp(3), 0, dp(3));
        list.addView(t, lp);
        views.put(m, t);
    }

    private void scrollDown() {
        scroll.post(new Runnable() {
            @Override public void run() { scroll.fullScroll(View.FOCUS_DOWN); }
        });
    }

    // ---------- peças ----------

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private TextView smallBtn(String label, View.OnClickListener l) {
        TextView t = text(label, 20, 0xFFB8F3FF);
        t.setGravity(Gravity.CENTER);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        t.setOnClickListener(l);
        return t;
    }

    private TextView chipBtn(String label, View.OnClickListener l) {
        TextView t = text(label, 12, 0xFFB8F3FF);
        t.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(0x33104A8A);
        g.setStroke(dp(1), 0xFF2FB8FF);
        t.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), dp(6), 0);
        t.setLayoutParams(lp);
        t.setOnClickListener(l);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    /** Painel: o botão Voltar recolhe para a bolha. */
    private final class Panel extends LinearLayout {
        Panel(Context c) {
            super(c);
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent ev) {
            if (ev.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                if (ev.getAction() == KeyEvent.ACTION_UP) hidePanel();
                return true;
            }
            return super.dispatchKeyEvent(ev);
        }
    }

    /** A bolha pequena: núcleo azul que pulsa conforme o estado, com contador de novidades. */
    private static final class Bubble extends View {
        private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int badge = 0;

        Bubble(Context c) {
            super(c);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(4f);
            dot.setColor(0xFFE53935);
            num.setColor(0xFFFFFFFF);
            num.setTextAlign(Paint.Align.CENTER);
            num.setTextSize(22f);
        }

        void setBadge(int n) {
            badge = n;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth();
            float cx = w / 2f;
            float cy = getHeight() / 2f;
            float r = w / 2f - 6f;
            float pulse = 0.5f + 0.5f * (float) Math.sin(System.nanoTime() / 2.2e8);
            int st = Hub.state;
            float k = st == Hub.IDLE ? 0.03f : 0.10f + 0.12f * Math.max(Hub.level, pulse * 0.5f);
            core.setShader(new RadialGradient(cx, cy, r * (1f + k), new int[]{0xFFD9F8FF, 0xFF2FB8FF, 0xCC103A6B},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r * (1f + k * 0.4f), core);
            ring.setColor(st == Hub.LISTENING ? 0xFF7FFFB0 : st == Hub.THINKING ? 0xFFFFD27F : 0xFF2FB8FF);
            c.drawCircle(cx, cy, r + 2f, ring);
            if (badge > 0) {
                c.drawCircle(w - 14f, 14f, 13f, dot);
                c.drawText(String.valueOf(badge), w - 14f, 22f, num);
            }
            postInvalidateOnAnimation();
        }
    }
}
