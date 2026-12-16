package com.jarvins.app;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Mensagens recebidas (WhatsApp etc.), lidas das notificações. Ficam só na memória do app.
 * Permite ler em voz alta e responder pela própria notificação, sem abrir o app da conversa.
 */
final class Inbox {
    private Inbox() {}

    static final class Msg {
        String conv, sender, text;
        long time;
        boolean read;
    }

    static final class Conv {
        String key, title, pkg;
        Notification.Action reply;
        long time;
        final List<Msg> msgs = new ArrayList<>();
    }

    interface Listener {
        void onMessage(Msg m, Conv c);
    }

    private static final Map<String, Conv> convs = new LinkedHashMap<>();
    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    static void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    static void removeListener(Listener l) {
        listeners.remove(l);
    }

    static void post(String pkg, String title, String sender, String text, Notification.Action reply) {
        Msg m = new Msg();
        m.conv = title;
        m.sender = sender == null || sender.isEmpty() ? title : sender;
        m.text = text;
        m.time = System.currentTimeMillis();
        Conv c;
        synchronized (convs) {
            String key = pkg + "|" + Text.norm(title);
            c = convs.remove(key);
            if (c == null) {
                c = new Conv();
                c.key = key;
                c.title = title;
                c.pkg = pkg;
            }
            if (reply != null) c.reply = reply;
            c.time = m.time;
            Msg last = c.msgs.isEmpty() ? null : c.msgs.get(c.msgs.size() - 1);
            if (last != null && last.text.equals(text) && last.sender.equals(m.sender)) {
                m = last;                       // a mesma notificação atualizada: não repete
            } else {
                c.msgs.add(m);
                while (c.msgs.size() > 12) c.msgs.remove(0);
            }
            convs.put(key, c);                  // a mais recente fica por último
            while (convs.size() > 20) convs.remove(convs.keySet().iterator().next());
        }
        for (Listener l : listeners) {
            try {
                l.onMessage(m, c);
            } catch (Exception ignored) { }
        }
    }

    /** O usuário abriu/dispensou a notificação: considera lidas. */
    static void markRead(String pkg, String title) {
        synchronized (convs) {
            Conv c = convs.get(pkg + "|" + Text.norm(title));
            if (c != null) for (Msg m : c.msgs) m.read = true;
        }
    }

    static int unread() {
        int n = 0;
        synchronized (convs) {
            for (Conv c : convs.values()) for (Msg m : c.msgs) if (!m.read) n++;
        }
        return n;
    }

    static Conv last() {
        synchronized (convs) {
            Conv r = null;
            for (Conv c : convs.values()) r = c;
            return r;
        }
    }

    static Conv find(String who) {
        String q = Text.norm(who);
        if (q.isEmpty()) return last();
        synchronized (convs) {
            Conv best = null;
            for (Conv c : convs.values()) {
                String t = Text.norm(c.title);
                if (t.equals(q) || t.contains(q) || q.contains(t)) best = c;   // a mais recente que combina
            }
            return best;
        }
    }

    /** Frase falada com as mensagens não lidas (e marca como lidas). */
    static String readUnread() {
        List<String> parts = new ArrayList<>();
        int total = 0;
        synchronized (convs) {
            for (Conv c : convs.values()) {
                for (Msg m : c.msgs) {
                    if (m.read) continue;
                    total++;
                    if (parts.size() < 5) {
                        boolean group = !m.sender.equals(c.title);
                        parts.add((group ? m.sender + " no grupo " + c.title : c.title) + " disse: " + m.text);
                    }
                    m.read = true;
                }
            }
        }
        if (total == 0) return "Você não tem mensagens novas.";
        StringBuilder sb = new StringBuilder(total == 1 ? "Você tem uma mensagem nova. " : "Você tem " + total + " mensagens novas. ");
        for (String p : parts) sb.append(p).append(". ");
        if (total > parts.size()) sb.append("E mais ").append(total - parts.size()).append(".");
        return sb.toString().trim();
    }

    /** Responde pela notificação. Sem notificação ativa, abre a conversa com a mensagem pronta. */
    static String reply(Context c, String who, String body) {
        Conv cv = (who == null || who.trim().isEmpty()) ? last() : find(who);
        if (cv == null) {
            if (who != null && !who.trim().isEmpty()) return Messenger.send(c, who, body, "whatsapp");
            return "Não tenho nenhuma mensagem recente para responder.";
        }
        if (cv.reply == null || cv.reply.actionIntent == null || cv.reply.getRemoteInputs() == null) {
            return Messenger.send(c, cv.title, body, "whatsapp");
        }
        try {
            RemoteInput[] ris = cv.reply.getRemoteInputs();
            Intent fill = new Intent();
            Bundle results = new Bundle();
            for (RemoteInput ri : ris) results.putCharSequence(ri.getResultKey(), body);
            RemoteInput.addResultsToIntent(ris, fill, results);
            cv.reply.actionIntent.send(c, 0, fill);
            markRead(cv.pkg, cv.title);
            return "Respondi para " + cv.title + ".";
        } catch (PendingIntent.CanceledException e) {
            return Messenger.send(c, cv.title, body, "whatsapp");
        } catch (Exception e) {
            return "Não consegui responder agora.";
        }
    }
}
