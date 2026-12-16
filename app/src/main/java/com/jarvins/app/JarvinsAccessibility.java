package com.jarvins.app;

import android.accessibilityservice.AccessibilityService;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Faz por você, quando o Jarvins acabou de abrir o app:
 * - WhatsApp: toca em "Enviar".
 * - ChatGPT: escreve a mensagem (se o app não a trouxe pronta) e toca em enviar.
 */
public class JarvinsAccessibility extends AccessibilityService {
    static volatile boolean connected = false;
    private static volatile long armedUntil = 0;
    private static volatile long gptUntil = 0;
    private static volatile String gptText = null;
    private static volatile boolean gptSpeak = true;
    private static volatile long readUntil = 0;
    private static volatile String readSent = null;
    private static volatile String answer = "";
    private final Handler handler = new Handler(Looper.getMainLooper());

    static void arm() {
        armedUntil = SystemClock.elapsedRealtime() + 20000;
    }

    static void armChatGpt(String text) {
        armChatGpt(text, false);
    }

    /** @param speak ler a resposta do ChatGPT em voz alta quando ela terminar */
    static void armChatGpt(String text, boolean speak) {
        gptSpeak = speak;
        gptText = text;
        gptUntil = SystemClock.elapsedRealtime() + 30000;
    }

    @Override
    protected void onServiceConnected() {
        connected = true;
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        connected = false;
        return super.onUnbind(intent);
    }

    @Override
    public void onInterrupt() { }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent ev) {
        long now = SystemClock.elapsedRealtime();
        boolean wa = now <= armedUntil;
        boolean gpt = now <= gptUntil;
        boolean reading = now <= readUntil;
        if (!wa && !gpt && !reading) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        CharSequence pkg = root.getPackageName();
        if (pkg == null) return;
        String p = pkg.toString();
        if (gpt && p.equals("com.openai.chatgpt")) {
            handleChatGpt(root);
            return;
        }
        if (reading && p.equals("com.openai.chatgpt")) {
            collectAnswer(root);
            return;
        }
        if (wa && (p.equals("com.whatsapp") || p.equals("com.whatsapp.w4b"))) {
            handleWhatsApp(root, p);
        }
    }

    // ---------- WhatsApp ----------

    private void handleWhatsApp(AccessibilityNodeInfo root, String p) {
        AccessibilityNodeInfo send = null;
        try {
            List<AccessibilityNodeInfo> byId = root.findAccessibilityNodeInfosByViewId(p + ":id/send");
            if (byId != null && !byId.isEmpty()) send = byId.get(0);
        } catch (Exception ignored) { }
        if (send == null) send = findSend(root, 0);
        if (send != null && clickUp(send)) armedUntil = 0;
    }

    private AccessibilityNodeInfo findSend(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 14) return null;
        CharSequence d = n.getContentDescription();
        if (d != null) {
            String s = d.toString();
            if (s.equalsIgnoreCase("Enviar") || s.equalsIgnoreCase("Send")) return n;
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = findSend(n.getChild(i), depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    // ---------- ChatGPT ----------

    private void handleChatGpt(AccessibilityNodeInfo root) {
        String text = gptText;
        if (text == null) return;
        AccessibilityNodeInfo edit = findEditable(root, 0);
        if (edit == null) return;
        CharSequence cur = edit.getText();
        String c = cur == null ? "" : cur.toString().toLowerCase();
        String first = text.toLowerCase();
        if (first.length() > 20) first = first.substring(0, 20);
        if (!c.contains(first)) {
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            return; // o botão de enviar só aparece depois que há texto; o próximo evento continua
        }
        AccessibilityNodeInfo send = findGptSend(root, 0);
        if (send != null && clickUp(send)) {
            readSent = text;
            answer = "";
            readUntil = SystemClock.elapsedRealtime() + 120000;
            gptUntil = 0;
            gptText = null;
        }
    }

    // ---------- ler a resposta do ChatGPT (melhor esforço: depende da tela do app) ----------

    private void collectAnswer(AccessibilityNodeInfo root) {
        String sent = readSent;
        if (sent == null) return;
        List<String> texts = new ArrayList<>();
        gather(root, texts, 0);
        String key = sent.toLowerCase();
        if (key.length() > 25) key = key.substring(0, 25);
        int idx = -1;
        for (int i = 0; i < texts.size(); i++) {
            if (texts.get(i).toLowerCase().contains(key)) idx = i;
        }
        if (idx < 0) return;
        StringBuilder sb = new StringBuilder();
        for (int i = idx + 1; i < texts.size(); i++) {
            String t = texts.get(i);
            if (t.length() < 3) continue;
            if (t.matches("(?i)^(chatgpt|copiar|copy|pergunte.*|ask.*|enviar|send)$")) continue;
            sb.append(t).append(' ');
        }
        String a = sb.toString().trim();
        if (a.isEmpty() || a.equals(answer)) return;
        answer = a;
        handler.removeCallbacks(deliver);
        handler.postDelayed(deliver, 3000);   // só entrega quando o texto parar de mudar
    }

    private final Runnable deliver = new Runnable() {
        @Override public void run() {
            final String a = answer;
            if (a == null || a.isEmpty() || readUntil == 0) return;
            readUntil = 0;
            readSent = null;
            final android.content.Context c = getApplicationContext();
            ChatLog.add("bot", "ChatGPT: " + a);
            if (gptSpeak) {
                Assistant.background(new Runnable() {
                    @Override public void run() {
                        Speaker.get(c).speak("O ChatGPT respondeu: " + a);
                    }
                });
            }
        }
    };

    private void gather(AccessibilityNodeInfo n, List<String> out, int depth) {
        if (n == null || depth > 30 || out.size() > 200) return;
        CharSequence t = n.getText();
        if (t != null && t.length() > 0 && !n.isEditable()) out.add(t.toString().trim());
        for (int i = 0; i < n.getChildCount(); i++) gather(n.getChild(i), out, depth + 1);
    }

    private AccessibilityNodeInfo findEditable(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 22) return null;
        if (n.isEditable()) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = findEditable(n.getChild(i), depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    private AccessibilityNodeInfo findGptSend(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 22) return null;
        CharSequence d = n.getContentDescription();
        if (d != null) {
            String s = d.toString().toLowerCase();
            if ((s.contains("enviar") || s.contains("send"))
                    && !s.matches(".*(voz|voice|audio|áudio|anexar|attach|arquivo|file|foto|photo|camera|câmera|compartilh|share|feedback|copiar|copy).*")) {
                return n;
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = findGptSend(n.getChild(i), depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    private boolean clickUp(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo n = node;
        while (n != null && !n.isClickable()) n = n.getParent();
        return n != null && n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }
}
