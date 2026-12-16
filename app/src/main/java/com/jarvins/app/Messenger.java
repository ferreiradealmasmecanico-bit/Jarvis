package com.jarvins.app;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.telephony.SmsManager;

import java.net.URLEncoder;
import java.util.ArrayList;

/** Envio de mensagens: SMS direto e WhatsApp (abre a conversa pronta e o serviço de acessibilidade toca em Enviar). */
final class Messenger {
    private Messenger() {}

    static final class Contact {
        String name;
        String number;
    }

    static Contact findContact(Context c, String query) {
        if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null;
        String q = Text.norm(query);
        if (q.isEmpty()) return null;
        String[] words = q.split(" ");
        Contact best = null;
        int bestScore = 0;
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER}, null, null, null);
            while (cur != null && cur.moveToNext()) {
                String name = cur.getString(0);
                String num = cur.getString(1);
                if (name == null || num == null) continue;
                String n = Text.norm(name);
                int s = 0;
                if (n.equals(q)) s = 100;
                else if (n.startsWith(q)) s = 80;
                else if (n.contains(q)) s = 60;
                else {
                    boolean all = true;
                    for (String w : words) {
                        if (!n.contains(w)) { all = false; break; }
                    }
                    if (all) s = 40;
                }
                if (s > bestScore) {
                    bestScore = s;
                    best = new Contact();
                    best.name = name;
                    best.number = num;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        return best;
    }

    private static String digits(String number) {
        String d = number.replaceAll("[^0-9]", "");
        if (d.startsWith("00")) d = d.substring(2);
        if (d.startsWith("0")) d = d.substring(1);
        if (d.length() == 10 || d.length() == 11) d = "55" + d;
        return d;
    }

    /** @return frase para ser falada com o resultado. */
    static String send(Context c, String contactName, String text, String channel) {
        Contact ct = findContact(c, contactName);
        if (ct == null) {
            if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                return "Preciso da permissão de contatos para achar " + contactName + ".";
            }
            return "Não achei " + contactName + " na sua agenda.";
        }
        if ("sms".equals(channel)) {
            if (c.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                return "Preciso da permissão de SMS para enviar.";
            }
            try {
                SmsManager sm = SmsManager.getDefault();
                ArrayList<String> parts = sm.divideMessage(text);
                sm.sendMultipartTextMessage(ct.number, null, parts, null, null);
                return "Mensagem enviada por SMS para " + ct.name + ".";
            } catch (Exception e) {
                return "Não consegui enviar o SMS.";
            }
        }
        String pkg = AppIndex.isInstalled(c, "com.whatsapp") ? "com.whatsapp"
                : (AppIndex.isInstalled(c, "com.whatsapp.w4b") ? "com.whatsapp.w4b" : null);
        if (pkg == null) return "O WhatsApp não está instalado.";
        try {
            String url = "https://wa.me/" + digits(ct.number) + "?text=" + URLEncoder.encode(text, "UTF-8");
            boolean auto = JarvinsAccessibility.connected;
            if (auto) JarvinsAccessibility.arm();
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                c.startActivity(i);
            } catch (Exception ignored) { }
            if (!Hub.uiVisible && Root.available()) {
                Root.run("am start --user 0 -a android.intent.action.VIEW -p " + pkg + " -d " + Root.sq(url), 15);
            }
            return auto ? "Mandando a mensagem para " + ct.name + " pelo WhatsApp."
                    : "Deixei a mensagem para " + ct.name + " pronta no WhatsApp. Toque em enviar, porque o serviço de acessibilidade do Jarvins está desligado.";
        } catch (Exception e) {
            return "Não consegui abrir o WhatsApp.";
        }
    }

    /** Abre o app do ChatGPT com a mensagem e (com a acessibilidade ligada) toca em enviar. */
    static String sendToChatGpt(Context c, String text) {
        return sendToChatGpt(c, text, false);
    }

    /** @param speakAnswer lê a resposta do ChatGPT em voz alta (se a acessibilidade conseguir ler a tela) */
    static String sendToChatGpt(Context c, String text, boolean speakAnswer) {
        String pkg = "com.openai.chatgpt";
        if (!AppIndex.isInstalled(c, pkg)) return "O app do ChatGPT não está instalado.";
        boolean auto = JarvinsAccessibility.connected;
        if (auto) JarvinsAccessibility.armChatGpt(text, speakAnswer);
        boolean started = false;
        try {
            Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, text).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            started = true;
        } catch (Exception ignored) { }
        if (!Hub.uiVisible && Root.available()) {
            String o = Root.run("am start --user 0 -a android.intent.action.SEND -t text/plain -p " + pkg
                    + " --es android.intent.extra.TEXT " + Root.sq(text), 15);
            started = o != null && !o.contains("Error") && !o.contains("unable");
        }
        if (!started) AppIndex.launch(c, pkg);
        return auto ? "Mandando para o ChatGPT."
                : "Abri o ChatGPT com a mensagem pronta. Toque em enviar, porque a acessibilidade do Jarvins está desligada.";
    }
}
