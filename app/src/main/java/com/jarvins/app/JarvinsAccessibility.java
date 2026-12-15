package com.jarvins.app;

import android.accessibilityservice.AccessibilityService;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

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

    static void arm() {
        armedUntil = SystemClock.elapsedRealtime() + 20000;
    }

    static void armChatGpt(String text) {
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
        if (!wa && !gpt) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        CharSequence pkg = root.getPackageName();
        if (pkg == null) return;
        String p = pkg.toString();
        if (gpt && p.equals("com.openai.chatgpt")) {
            handleChatGpt(root);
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
            gptUntil = 0;
            gptText = null;
        }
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
