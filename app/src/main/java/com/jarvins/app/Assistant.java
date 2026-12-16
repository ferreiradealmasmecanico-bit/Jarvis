package com.jarvins.app;

import android.content.Context;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Ponto único para "o usuário disse/escreveu algo": roda o Brain, mostra no histórico e fala (se pedido). */
final class Assistant {
    private Assistant() {}

    static final class Result {
        String text;
        boolean listenAgain;
    }

    private static final ExecutorService POOL = Executors.newCachedThreadPool();

    /** Executa agora, na thread atual, e só volta depois de terminar de falar. */
    static Result exec(final Context c, String text, final boolean speak) {
        final Context app = c.getApplicationContext();
        if (text == null || text.trim().isEmpty()) return null;
        ChatLog.add("user", text);
        final ChatLog.Msg bot = ChatLog.add("bot", "…");
        final boolean[] first = {true};
        Hub.state = Hub.THINKING;
        Brain.Reply r;
        try {
            r = Brain.get(app).handle(text, new Brain.Sink() {
                @Override public void onSentence(String s) {
                    if (first[0]) {
                        first[0] = false;
                        ChatLog.set(bot, s);
                    } else {
                        ChatLog.append(bot, " " + s);
                    }
                    if (speak) Speaker.get(app).enqueue(s);
                }
            });
        } catch (Throwable t) {
            r = new Brain.Reply("Tive um erro ao executar isso.");
        }
        if (!r.spoken) {
            String shown = r.text == null || r.text.trim().isEmpty() ? "Pronto." : r.text;
            ChatLog.set(bot, shown);
            if (speak) Speaker.get(app).enqueue(shown);
        }
        if (r.searchQuery != null) Surface.showSearch(app, r.searchQuery, r.searchTab);
        if (speak) Speaker.get(app).waitIdle();
        Hub.state = Hub.IDLE;
        Result o = new Result();
        o.text = r.text;
        o.listenAgain = r.listenAgain;
        return o;
    }

    /** Executa em segundo plano (usado pela barra de texto). */
    static void ask(final Context c, final String text, final boolean speak) {
        POOL.execute(new Runnable() {
            @Override public void run() {
                exec(c, text, speak);
            }
        });
    }

    /** Escreve para o app do ChatGPT (e, se a acessibilidade estiver ligada, lê a resposta de volta). */
    static void toChatGpt(final Context c, final String text, final boolean speak) {
        POOL.execute(new Runnable() {
            @Override public void run() {
                ChatLog.add("user", "ChatGPT ← " + text);
                String r = Messenger.sendToChatGpt(c.getApplicationContext(), text, speak);
                ChatLog.add("info", r);
            }
        });
    }

    /** Responde a uma mensagem recebida (WhatsApp etc.) pela notificação. */
    static void replyTo(final Context c, final String who, final String text) {
        POOL.execute(new Runnable() {
            @Override public void run() {
                ChatLog.add("user", "Responder" + (who == null || who.isEmpty() ? "" : " " + who) + ": " + text);
                ChatLog.add("info", Inbox.reply(c.getApplicationContext(), who, text));
            }
        });
    }

    static void background(Runnable r) {
        POOL.execute(r);
    }
}
