package com.jarvins.app;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Histórico da conversa (voz e texto), compartilhado pela tela, pela barra de texto e pela bolha sobre outros apps. */
final class ChatLog {
    private ChatLog() {}

    static final class Msg {
        final String role;          // "user", "bot" ou "info"
        volatile String text;
        final long time = System.currentTimeMillis();

        Msg(String role, String text) {
            this.role = role;
            this.text = text;
        }
    }

    interface Listener {
        /** Pode ser chamado de qualquer thread. */
        void onChanged(Msg m, boolean added);
    }

    private static final List<Msg> items = new ArrayList<>();
    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    static synchronized List<Msg> snapshot() {
        return new ArrayList<>(items);
    }

    static Msg add(String role, String text) {
        Msg m = new Msg(role, text);
        synchronized (ChatLog.class) {
            items.add(m);
            while (items.size() > 60) items.remove(0);
        }
        fire(m, true);
        return m;
    }

    static void set(Msg m, String text) {
        m.text = text;
        fire(m, false);
    }

    static void append(Msg m, String more) {
        m.text = m.text + more;
        fire(m, false);
    }

    static void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    static void removeListener(Listener l) {
        listeners.remove(l);
    }

    private static void fire(Msg m, boolean added) {
        for (Listener l : listeners) {
            try {
                l.onChanged(m, added);
            } catch (Exception ignored) { }
        }
    }
}
