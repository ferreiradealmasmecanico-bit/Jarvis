package com.jarvins.app;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decide o que fazer com o que o usuário falou ou escreveu:
 * 1) pedidos simples (música, abrir app, mensagem, pesquisa, hora) são resolvidos aqui mesmo, rápido e offline;
 * 2) o resto vai para a IA do servidor — respondendo AOS POUCOS (frase por frase) para começar a falar logo;
 * 3) sem servidor ou sem internet, vai para o módulo Jarvin (root) ou para o modo pesquisa.
 */
final class Brain {
    private interface Act { String run(); }

    /** Recebe cada frase da resposta assim que ela fica pronta (para falar/mostrar na hora). */
    interface Sink { void onSentence(String s); }

    static final class Reply {
        String text;
        boolean spoken;          // as frases já foram entregues ao Sink
        boolean listenAgain;     // o Jarvins fez uma pergunta: escute a resposta
        String searchQuery;      // abrir o modo pesquisa com isto
        String searchTab = "all";

        Reply(String t) {
            text = t;
        }
    }

    private static final String SYSTEM = "Você é o Jarvins, assistente de voz pessoal no celular do usuário. "
            + "Responda SEMPRE em português do Brasil, com no máximo duas frases curtas e naturais, pensadas para serem "
            + "faladas em voz alta, a menos que o usuário peça mais detalhes: sem markdown, sem listas, sem emojis, "
            + "sem links e sem símbolos. Quando o usuário pedir uma ação no aparelho, use as ferramentas. "
            + "Depois de usar uma ferramenta, diga em uma frase o que aconteceu, com base no resultado real. "
            + "Nunca invente resultados. Se não souber, diga que não sabe.";

    private static final Pattern P_MSG = Pattern.compile(
            "(?i)\\b(?:mand[ae]r?|envi[ae]r?)\\b\\s+(?:uma\\s+|um\\s+)?(?:mensagem|msg|zap|sms|whats\\w*)?\\s*"
                    + "(?:(?:no|pelo|por|via)\\s+(?:whatsapp|zap|sms|whats\\w*)\\s*)?(?:para|pra|pro|a|ao)\\s+(.+?)\\s+"
                    + "(?:dizendo|falando|escrevendo|avisando|com o texto|que diz)\\s*(?:que\\s+)?(.+)$",
            Pattern.UNICODE_CASE);
    private static final Pattern P_GPT = Pattern.compile(
            "(?i)\\b(?:mand[ae]r?|envi[ae]r?|pergunt[ae]r?|escrev[ae]r?|fal[ae]r?|diz(?:er)?)\\b[^,:]*?\\b(?:para|pra|pro|ao|no|com)\\s+(?:o\\s+)?"
                    + "(?:chat\\s*gpt|chat\\s*g\\s*p\\s*t|chat\\s*gepeto|gepeto|chat\\s*gipiti|chat\\s*jipiti)\\b\\s*[,:]?\\s*"
                    + "(?:dizendo|falando|escrevendo|perguntando|avisando)?\\s*(?:que\\s+)?(.+)$",
            Pattern.UNICODE_CASE);
    private static final Pattern P_REPLY_TO = Pattern.compile(
            "(?i)^\\s*(?:responder|responda|responde|retornar|retorne)\\s+(?:para\\s+|pra\\s+|pro\\s+|a\\s+|ao\\s+|o\\s+)?(.+?)\\s+"
                    + "(?:dizendo|falando|escrevendo|com o texto|que diz)\\s*(?:que\\s+)?(.+)$", Pattern.UNICODE_CASE);
    private static final Pattern P_REPLY_LAST = Pattern.compile(
            "(?i)^\\s*(?:responder|responda|responde)\\s+(?:dizendo|falando|escrevendo)\\s*(?:que\\s+)?(.+)$", Pattern.UNICODE_CASE);
    private static final Pattern P_REPLY_AI = Pattern.compile(
            "^(?:responder|responda|responde)\\s*(?:para |pra |pro |a |ao )?(.*?)\\s*(?:com ia|com a ia|por mim|sozinho|automaticamente|com uma sugestao)$");
    private static final Pattern P_SUGGEST = Pattern.compile(
            "^(?:sugira|sugere|sugerir|me de|me da)\\s+(?:uma\\s+)?resposta.*$");
    private static final Pattern P_READ = Pattern.compile(
            "^(?:(?:ler|le|leia|ver|veja|mostrar|mostra|me le|me leia)\\s+)?(?:as |minhas |as minhas |novas |alguma |algum |tem |tenho )*"
                    + "(?:mensagens?|msgs?|zaps?|whats\\w*)(?: novas?| nao lidas?| recentes?)?$");
    private static final Pattern P_BT_ON = Pattern.compile(
            "^(?:conectar|conecta|conecte)\\s+(?:no |na |nos |nas |ao |a |o |com o |com a |com |meu |minha |meus |minhas )*(.+)$");
    private static final Pattern P_BT_OFF = Pattern.compile(
            "^(?:desconectar|desconecta|desconecte)\\s+(?:do |da |dos |das |de |o |a |meu |minha |meus |minhas )*(.+)$");
    private static final Pattern P_BT_LIST = Pattern.compile(
            "^(?:quais|qual|lista|listar|liste|mostre|me diga|diga)(?: os| as| meus| minhas)* (?:aparelhos|dispositivos|fones)(?: bluetooth)?(?: pareados?| conectados?)?$");
    private static final Pattern P_OPEN = Pattern.compile(
            "^(?:abrir|abra|abre|abri|inicie|iniciar|execute|executar|lance|lancar)\\s+(?:o |a |os |as |um |uma )?(?:aplicativo |app |aplicacao )?(.+)$");
    private static final Pattern P_SEARCH_ASK = Pattern.compile(
            "^(?:modo pesquisa|pesquisar|pesquisa|buscar|procurar|fazer uma pesquisa|fazer pesquisa)$");
    private static final Pattern P_SEARCH_MEDIA = Pattern.compile(
            "^(?:(?:me )?(?:mostr[a-z]*|busc[a-z]*|procur[a-z]*|pesquis[a-z]*|ve|ver)\\s+)?(?:as |os |umas |uns |algumas |alguns )?"
                    + "(imagens?|fotos?|videos?)\\s+(?:de |do |da |dos |das |sobre )(.+)$");
    private static final Pattern P_SEARCH = Pattern.compile(
            "^(?:pesquis[a-z]*|procur[a-z]*|busc[a-z]*)\\s+(?:na internet |no google |na web |online )?(?:sobre |por |pelo |pela |a respeito de )?(.+)$");
    private static final Pattern P_LIST = Pattern.compile(
            "^(?:tocar|toca|toque|coloca|colocar|coloque|poe|bota|botar|reproduzir|reproduza|ligar|liga|quero ouvir|quero escutar|ouvir|escutar)"
                    + "(?: as| a| o| os| minhas| minha| meu| meus| uma| umas| um| algo| alguma| algum| de| da| do)*"
                    + "(?: musicas?| som| playlist| biblioteca| lista| cancoes)?"
                    + "(?: favoritas?| favoritos?| preferidas?| preferidos?| normais| normal| comuns| outras| restantes?| todas| tudo| aleatorias?| aleatorio)*$");
    private static final Pattern P_PLAY = Pattern.compile(
            "^(?:tocar|toca|toque|coloca|colocar|coloque|poe|bota|botar|reproduzir|reproduza)\\s+(?:a |o |as |os )?"
                    + "(?:musica |cancao |faixa |album |banda |cantor |cantora )?(.+)$");
    private static final Pattern P_VOL = Pattern.compile(
            "^(?:colocar |coloque |ajustar |ajuste )?(?:o )?volume (?:em |para |no )?(\\d{1,3})(?: por cento)?$");
    private static final Pattern ACTION = Pattern.compile(
            "\\b(abr\\w*|fech\\w*|mand\\w*|envi\\w*|toc\\w*|music\\w*|bateria|rede|wifi|wi fi|bluetooth|apag\\w*|limp\\w*|escane\\w*|"
                    + "brilho|volume|pesquis\\w*|procur\\w*|mensage\\w*|zap|whats\\w*|chat ?gpt|resum\\w*|arquivo\\w*|foto\\w*|armazen\\w*|"
                    + "root|modo|desinstal\\w*|lanterna|lig\\w*|desl\\w*|conect\\w*|agenda|contato\\w*|sms|respond\\w*|ler|leia|tela|"
                    + "silenc\\w*|vibr\\w*|alarme|app|aplicativo\\w*|celular|aparelho|instal\\w*|otimiz\\w*|seguranc\\w*|visita|lixeira|"
                    + "notifica\\w*|ligac\\w*|captura\\w*|video\\w*|audio\\w*|download\\w*|document\\w*|ative|ativa|desative|desativa)\\b");

    private static Brain inst;

    static synchronized Brain get(Context c) {
        if (inst == null) inst = new Brain(c.getApplicationContext());
        return inst;
    }

    private final Context ctx;
    private volatile Attachment pending;
    private Act confirmAct;
    private long confirmUntil;
    private long choiceUntil;
    private long searchUntil;
    private String needConfirm;
    private volatile String toolSearchQ;
    private volatile String toolSearchTab;
    private JSONArray toolsCache;
    private final List<String[]> hist = new ArrayList<>();

    private Brain(Context c) {
        ctx = c;
    }

    void setPending(Attachment a) {
        pending = a;
    }

    boolean hasPending() {
        return pending != null;
    }

    private static Reply R(String s) {
        return new Reply(s);
    }

    private static Reply ask(String s) {
        Reply r = new Reply(s);
        r.listenAgain = true;
        return r;
    }

    // =====================================================================

    Reply handle(String raw, Sink sink) {
        String t = Text.norm(raw);
        if (t.isEmpty()) return R("");
        try {
            if (confirmAct != null) {
                Act a = confirmAct;
                confirmAct = null;
                if (System.currentTimeMillis() < confirmUntil
                        && t.matches("^(sim|confirmo|confirmado|confirmar|pode|pode sim|claro|isso|isso mesmo|positivo|manda ver|envia|envie)( .*)?$")) {
                    return R(a.run());
                }
                return R("Cancelei.");
            }
            if (System.currentTimeMillis() < choiceUntil) {
                choiceUntil = 0;
                Reply r = musicChoice(t);
                if (r != null) return r;
            }
            if (System.currentTimeMillis() < searchUntil) {
                searchUntil = 0;
                if (!t.matches("^(cancelar|cancela|deixa|deixa pra la|esquece|nada).*")) return searchReply(raw.trim(), "all");
            }
            Attachment att = pending;
            if (att != null) {
                pending = null;
                return R(analyze(att, raw));
            }
            Reply r = local(raw, t);
            if (r != null) return r;
            return ai(raw, t, sink);
        } catch (IOException e) {
            return R("Não consegui falar com a IA agora. Confira a internet e o servidor nas configurações.");
        } catch (Exception e) {
            return R("Tive um problema ao fazer isso.");
        }
    }

    // ---------------------------------------------------------------------
    // Pedidos simples (rápidos, sem IA)
    // ---------------------------------------------------------------------

    private Reply local(String raw, String t) {
        MusicPlayer mu = MusicPlayer.get(ctx);
        Matcher m;

        if (t.matches("^(que horas sao|que horas e|qual a hora|qual e a hora|me diga as horas|horas)$")) {
            return R(horaFalada());
        }
        if (t.matches("^(bom dia|boa tarde|boa noite)( jarvin| jarvis| jarvins| tudo bem)*$")
                || t.matches("^(resumo do dia|meu resumo|me atualize|me atualiza|o que tem pra hoje|o que tem para hoje)$")) {
            return bomDia();
        }
        if (t.matches("^(ola|oi|e ai)( jarvin| jarvis| jarvins)?$")) {
            return R(horaFalada() + " Em que posso ajudar?");
        }

        // ----- música -----
        if (t.matches("^(pausar|pausa|pause|parar|para|pare)( a| o)?( musica| som| tudo| de tocar)?$")) {
            if (!mu.isPlaying()) return R("Não tem nada tocando.");
            mu.pause();
            return R("Pausado.");
        }
        if (t.matches("^(continuar|continua|continue|retomar|retome|despausar|volta a tocar|voltar a tocar)( a| o)?( musica| som)?$")) {
            mu.resume();
            return R("Continuando.");
        }
        if (t.matches(".*\\b(proxima|proximo|pular|pula|passa|passar|avancar)\\b.*") && (t.contains("musica") || t.length() < 16)) {
            if (!mu.hasQueue()) return R("Não tem música tocando.");
            mu.next();
            return R("Próxima.");
        }
        if (t.matches(".*\\b(anterior|volta a musica|voltar musica|volte a musica)\\b.*")) {
            if (!mu.hasQueue()) return R("Não tem música tocando.");
            mu.prev();
            return R("Voltando.");
        }
        if (t.matches("^(o que esta tocando|qual musica e essa|que musica e essa|qual essa musica)$")) {
            String n = mu.nowPlaying();
            return R(n.isEmpty() ? "Não tem nada tocando." : "Está tocando " + n + ".");
        }
        if (P_LIST.matcher(t).matches()) {
            return musicList(kindOf(t));
        }
        m = P_VOL.matcher(t);
        if (m.matches()) {
            int pct = Math.max(0, Math.min(100, Integer.parseInt(m.group(1))));
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * pct / 100f), 0);
            return R("Volume em " + pct + " por cento.");
        }
        if (t.matches("^(aumentar|aumenta|aumente|subir|sobe|suba|mais)( o)? volume$")) {
            adjustVolume(true);
            return R("Aumentei o volume.");
        }
        if (t.matches("^(diminuir|diminui|diminua|abaixar|abaixa|abaixe|baixar|baixa|baixe|menos)( o)? volume$")) {
            adjustVolume(false);
            return R("Diminuí o volume.");
        }
        m = P_PLAY.matcher(t);
        if (m.matches() && !t.startsWith("toque no") && !t.startsWith("toque na")) {
            return playMusic(m.group(1));
        }

        // ----- mensagens recebidas (WhatsApp etc.) -----
        if (P_READ.matcher(t).matches()) return R(Inbox.readUnread());
        m = P_REPLY_AI.matcher(t);
        if (m.matches()) return suggestReply(m.group(1).trim());
        if (P_SUGGEST.matcher(t).matches()) return suggestReply("");
        m = P_REPLY_TO.matcher(raw.trim());
        if (m.find()) return R(Inbox.reply(ctx, m.group(1).trim(), m.group(2).trim()));
        m = P_REPLY_LAST.matcher(raw.trim());
        if (m.find()) return R(Inbox.reply(ctx, "", m.group(1).trim()));

        // ----- Bluetooth -----
        if (P_BT_LIST.matcher(t).matches()) return R(Bluetooth.list(ctx));
        m = P_BT_ON.matcher(t);
        if (m.matches() && !notBluetooth(m.group(1))) return R(Bluetooth.connect(ctx, btName(m.group(1)), true));
        m = P_BT_OFF.matcher(t);
        if (m.matches() && !notBluetooth(m.group(1))) return R(Bluetooth.connect(ctx, btName(m.group(1)), false));

        // ----- mensagem para o app do ChatGPT -----
        m = P_GPT.matcher(raw.trim());
        if (m.find()) {
            return R(Messenger.sendToChatGpt(ctx, m.group(1).trim(), Prefs.bool(ctx, "speak_chatgpt", true)));
        }

        // ----- mensagem -----
        m = P_MSG.matcher(raw.trim());
        if (m.find()) {
            String name = m.group(1).trim().replaceAll("(?i)^(o|a|os|as|meu|minha)\\s+", "");
            String body = m.group(2).trim();
            String channel = raw.toLowerCase().contains("sms") ? "sms" : "whatsapp";
            return R(Messenger.send(ctx, name, body, channel));
        }

        // ----- abrir app -----
        m = P_OPEN.matcher(t);
        if (m.matches()) {
            String alvo = m.group(1);
            if (!alvo.matches("^(arquivo|pasta|foto|fotos|video|videos|documento|documentos).*")) {
                AppIndex.App app = AppIndex.find(ctx, alvo);
                if (app != null) {
                    AppIndex.launch(ctx, app.pkg);
                    return R("Abrindo " + app.label + ".");
                }
            }
        }

        // ----- modo pesquisa -----
        if (P_SEARCH_ASK.matcher(t).matches()) {
            searchUntil = System.currentTimeMillis() + 25000;
            return ask("Modo pesquisa. O que você quer pesquisar?");
        }
        m = P_SEARCH_MEDIA.matcher(t);
        if (m.matches()) {
            String kind = m.group(1);
            return searchReply(m.group(2), kind.startsWith("video") ? "videos" : "images");
        }
        m = P_SEARCH.matcher(t);
        if (m.matches()) {
            String q = m.group(1);
            if (!q.matches("^(no celular|no aparelho|arquivos?|meus? |minhas? ).*")) {
                return searchReply(q, "all");
            }
        }
        return null;
    }

    /** "conectar no wifi / na internet..." não é Bluetooth: deixa seguir para o módulo. */
    private static boolean notBluetooth(String alvo) {
        return alvo.matches("^(wifi|wi fi|internet|rede|dados.*|vpn|hotspot|roteador|modem).*");
    }

    private static String btName(String alvo) {
        return alvo.matches("^(bluetooth|aparelho|aparelhos|dispositivo|dispositivos|um aparelho|um dispositivo)$") ? "" : alvo;
    }

    private String horaFalada() {
        Calendar c = Calendar.getInstance();
        int h = c.get(Calendar.HOUR_OF_DAY);
        int mi = c.get(Calendar.MINUTE);
        return mi == 0 ? "São " + h + " horas em ponto." : "São " + h + " e " + mi + ".";
    }

    private void adjustVolume(boolean up) {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        for (int i = 0; i < 3; i++) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, up ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
        }
    }

    // ---------------------------------------------------------------------
    // Música: favoritas, normais e todas
    // ---------------------------------------------------------------------

    /** 1 = favoritas, 2 = normais, 3 = todas, 0 = não disse. */
    private static int kindOf(String t) {
        if (t.contains("favorit") || t.contains("preferid")) return 1;
        if (t.contains("normai") || t.contains("normal") || t.contains("comuns") || t.contains("outras") || t.contains("restante")) return 2;
        if (t.contains("todas") || t.contains("tudo")) return 3;
        return 0;
    }

    private Reply musicList(int kind) {
        MusicPlayer mu = MusicPlayer.get(ctx);
        if (mu.library(false).isEmpty()) mu.library(true);
        int nf = mu.favoriteCount();
        int nn = mu.normalCount();
        if (nf + nn == 0) return R("Não achei músicas no celular. Confira a permissão de arquivos.");
        if (kind == 0) {
            if (nf == 0) return R("Você ainda não tem favoritas, então vou tocar as normais. " + playKind(2).text);
            if (nn == 0) return playKind(1);
            choiceUntil = System.currentTimeMillis() + 20000;
            return ask("Quer ouvir as suas favoritas ou as normais?");
        }
        return playKind(kind);
    }

    private Reply playKind(int kind) {
        MusicPlayer mu = MusicPlayer.get(ctx);
        if (kind == 1) {
            return R(mu.playFavorites(true) ? "Tocando suas músicas favoritas."
                    : "Você ainda não escolheu músicas favoritas. Abra as configurações do Jarvins para escolher.");
        }
        if (kind == 2) {
            return R(mu.playKind(2, true) ? "Tocando suas músicas normais." : "Você não tem músicas normais além das favoritas.");
        }
        return R(mu.playKind(3, true) ? "Tocando todas as suas músicas." : "Não achei músicas no celular.");
    }

    /** Resposta à pergunta "favoritas ou normais?". null = não era uma resposta; segue o fluxo normal. */
    private Reply musicChoice(String t) {
        int k = kindOf(t);
        if (k != 0) return playKind(k);
        if (t.matches(".*(tanto faz|qualquer|escolh|voce decide).*")) return playKind(1);
        return null;
    }

    private Reply playMusic(String query) {
        MusicPlayer mu = MusicPlayer.get(ctx);
        String q = Text.norm(query);
        if (q.isEmpty() || q.matches("^(musica|musicas|som|algo|alguma coisa|uma musica)$")) return musicList(0);
        String t = mu.playQuery(query);
        return R(t == null ? "Não achei " + query + " nas músicas do celular." : "Tocando " + t + ".");
    }

    private String musicControl(String acao) {
        MusicPlayer mu = MusicPlayer.get(ctx);
        switch (acao) {
            case "pausar": mu.pause(); return "Pausado.";
            case "continuar": mu.resume(); return "Continuando.";
            case "proxima": mu.next(); return "Próxima.";
            case "anterior": mu.prev(); return "Voltando.";
            case "parar": mu.stop(); return "Parei a música.";
            default: return "Ação de música desconhecida.";
        }
    }

    /** "Bom dia": começa com as músicas favoritas e, enquanto elas tocam, prepara o resumo do dia. */
    private Reply bomDia() {
        MusicPlayer mu = MusicPlayer.get(ctx);
        boolean started = false;
        if (!mu.isPlaying()) started = mu.playFavorites(true);
        if (started) mu.duck(false);
        final String[] holder = {null};
        Thread th = new Thread(new Runnable() {
            @Override public void run() {
                holder[0] = Briefing.build(ctx);
            }
        });
        th.start();
        if (started) {
            try {
                Thread.sleep(Math.max(0, Prefs.intv(ctx, "bomdia_intro_ms", 6000)));
            } catch (InterruptedException ignored) { }
        }
        try {
            th.join(20000);
        } catch (InterruptedException ignored) { }
        String text = holder[0];
        return R(text == null || text.isEmpty() ? "Bom dia!" : text);
    }

    // ---------------------------------------------------------------------
    // Pesquisa e mensagens
    // ---------------------------------------------------------------------

    private Reply searchReply(String query, String tab) {
        Reply r = new Reply("");
        r.searchQuery = query;
        r.searchTab = tab;
        Search.Result res = Search.start(ctx, query);
        if (tab.equals("images")) {
            r.text = "Aqui estão as imagens de " + query + ".";
        } else if (tab.equals("videos")) {
            r.text = "Aqui estão os vídeos de " + query + ".";
        } else {
            String s = Text.forSpeech(Search.awaitText(res, 3500), 330);
            r.text = s.isEmpty() ? "Mostrei os resultados da pesquisa sobre " + query + "."
                    : s + " Veja também os sites, imagens e vídeos na tela.";
        }
        return r;
    }

    private Reply suggestReply(String who) {
        Inbox.Conv cv = (who == null || who.isEmpty()) ? Inbox.last() : Inbox.find(who);
        if (cv == null || cv.msgs.isEmpty()) return R("Não tenho mensagens recentes para responder.");
        if (Prefs.str(ctx, "server", "").trim().isEmpty()) return R("Para sugerir respostas preciso do servidor de IA configurado.");
        final String title = cv.title;
        Inbox.Msg last = cv.msgs.get(cv.msgs.size() - 1);
        String draft = complete("Você escreve mensagens curtas de WhatsApp em português do Brasil.",
                "Escreva uma resposta curta, natural e simpática para esta mensagem recebida de " + title + ": \"" + last.text
                        + "\". Responda apenas com o texto da mensagem, sem aspas.", 80);
        if (draft == null || draft.trim().isEmpty()) return R("Não consegui pensar numa resposta agora.");
        final String d = draft.trim();
        confirmAct = new Act() {
            @Override public String run() { return Inbox.reply(ctx, title, d); }
        };
        confirmUntil = System.currentTimeMillis() + 30000;
        return ask("Sugiro responder para " + title + ": " + d + ". Quer que eu envie? Diga sim.");
    }

    // ---------------------------------------------------------------------
    // Módulo Magisk
    // ---------------------------------------------------------------------

    private String moduleText(String phrase, int limit) {
        String out = Root.jarvin(phrase, 150);
        if (out == null) return "Não consegui usar o root.";
        if (out.contains("MODULO_AUSENTE")) {
            return "O módulo Jarvin não está instalado ou ativo. Reinicie o celular depois de instalar.";
        }
        String s = Text.forSpeech(out, limit);
        return s.isEmpty() ? "O módulo não devolveu texto." : s;
    }

    private String runModule(String cmd) {
        final String c = cmd.trim();
        if (c.isEmpty()) return "Comando vazio.";
        if (!Root.available()) return "Sem acesso root; o módulo não pode ser usado.";
        if (Text.norm(c).matches("^(apag|desinstal|remov|exclu|delet|elimin|reinstal|restaur|hacker|lixeira esvaziar|sh |otimize forte).*")) {
            confirmAct = new Act() {
                @Override public String run() { return moduleText(c, 600); }
            };
            confirmUntil = System.currentTimeMillis() + 20000;
            needConfirm = "Você quer mesmo executar: " + c + "? Diga sim para confirmar.";
            return "Pedi confirmação ao usuário por voz. Não execute de novo.";
        }
        return moduleText(c, 1800);
    }

    // ---------------------------------------------------------------------
    // IA do servidor (compatível com /v1/chat/completions)
    // ---------------------------------------------------------------------

    private Reply ai(String raw, String t, Sink sink) throws Exception {
        String server = Prefs.str(ctx, "server", "").trim();
        if (!server.isEmpty()) {
            try {
                return chat(raw, t, sink);
            } catch (IOException e) {
                if (Root.available()) return R(moduleText(raw, 600));
                throw e;
            }
        }
        if (Root.available()) return R(moduleText(raw, 600));
        // sem IA configurada: o modo pesquisa responde com texto, sites, imagens e vídeos
        return searchReply(raw.trim(), "all");
    }

    private String url() {
        String base = Prefs.str(ctx, "server", "").trim();
        if (!base.startsWith("http")) base = "http://" + base;
        base = base.replaceAll("/+$", "");
        if (base.endsWith("/chat/completions")) return base;
        if (base.endsWith("/v1")) return base + "/chat/completions";
        return base + "/v1/chat/completions";
    }

    private String model() {
        String m = Prefs.str(ctx, "model", "").trim();
        return m.isEmpty() ? "default" : m;
    }

    private JSONArray tools() throws Exception {
        if (toolsCache == null) {
            toolsCache = new JSONArray(new String(Net.readAll(ctx.getAssets().open("tools.json")), "UTF-8"));
        }
        return toolsCache;
    }

    private void remember(String user, String assistant) {
        synchronized (hist) {
            hist.add(new String[]{"user", user});
            hist.add(new String[]{"assistant", assistant});
            while (hist.size() > 8) hist.remove(0);
        }
    }

    private static String stripThink(String c) {
        return c == null ? "" : c.replaceAll("(?s)<think>.*?</think>", "").trim();
    }

    /** Uma pergunta rápida à IA, sem ferramentas e sem histórico. null se falhar. */
    private String complete(String system, String user, int maxTokens) {
        try {
            JSONArray msgs = new JSONArray();
            msgs.put(new JSONObject().put("role", "system").put("content", system));
            msgs.put(new JSONObject().put("role", "user").put("content", user));
            JSONObject body = new JSONObject();
            body.put("model", model());
            body.put("messages", msgs);
            body.put("temperature", 0.3);
            body.put("max_tokens", maxTokens);
            JSONObject resp = new JSONObject(Net.postJson(url(), body.toString(), Prefs.str(ctx, "key", "").trim(), 25000));
            JSONObject msg = resp.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
            return stripThink(msg.isNull("content") ? "" : msg.optString("content", ""));
        } catch (Exception e) {
            return null;
        }
    }

    /** Resumo curto para o modo pesquisa quando a Wikipédia não tem o assunto. */
    String quickAnswer(String query) {
        return complete("Responda em até três frases curtas, em português do Brasil, sem markdown e de forma objetiva.", query, 200);
    }

    private static boolean needsTools(String t) {
        return ACTION.matcher(t).find();
    }

    private Reply chat(String text, String t, Sink sink) throws Exception {
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", SYSTEM));
        synchronized (hist) {
            for (String[] h : hist) msgs.put(new JSONObject().put("role", h[0]).put("content", h[1]));
        }
        msgs.put(new JSONObject().put("role", "user").put("content", text));
        needConfirm = null;
        toolSearchQ = null;
        toolSearchTab = null;
        boolean useTools = needsTools(t);

        // conversa comum: responde aos poucos, já falando a primeira frase
        if (!useTools && sink != null) {
            try {
                return stream(msgs, sink, text);
            } catch (IOException e) {
                // servidor sem suporte a "stream": segue no modo normal
            }
        }

        String key = Prefs.str(ctx, "key", "").trim();
        for (int step = 0; step < 5; step++) {
            JSONObject body = new JSONObject();
            body.put("model", model());
            body.put("messages", msgs);
            if (useTools) {
                body.put("tools", tools());
                body.put("tool_choice", "auto");
            }
            body.put("temperature", 0.4);
            body.put("max_tokens", 400);
            JSONObject resp = new JSONObject(Net.postJson(url(), body.toString(), key, 90000));
            JSONObject msg = resp.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
            JSONArray calls = msg.optJSONArray("tool_calls");
            if (calls == null || calls.length() == 0) {
                String c = stripThink(msg.isNull("content") ? "" : msg.optString("content", ""));
                remember(text, c);
                return finishTools(R(c.isEmpty() ? "Pronto." : c));
            }
            msgs.put(msg);
            for (int i = 0; i < calls.length(); i++) {
                JSONObject call = calls.getJSONObject(i);
                JSONObject fn = call.getJSONObject("function");
                String result = runTool(fn.optString("name", ""), fn.optString("arguments", "{}"));
                msgs.put(new JSONObject().put("role", "tool").put("tool_call_id", call.optString("id", "")).put("content", result));
            }
            if (needConfirm != null) {
                String q = needConfirm;
                needConfirm = null;
                return ask(q);
            }
        }
        return finishTools(R("Executei o que você pediu."));
    }

    /** Se a IA usou a ferramenta de pesquisa, abre o modo pesquisa junto com a resposta. */
    private Reply finishTools(Reply r) {
        if (toolSearchQ != null) {
            r.searchQuery = toolSearchQ;
            r.searchTab = toolSearchTab == null ? "all" : toolSearchTab;
            toolSearchQ = null;
        }
        return r;
    }

    // ----- resposta transmitida (SSE) -----

    private Reply stream(JSONArray msgs, Sink sink, String userText) throws Exception {
        JSONObject body = new JSONObject();
        body.put("model", model());
        body.put("messages", msgs);
        body.put("temperature", 0.4);
        body.put("max_tokens", 300);
        body.put("stream", true);
        HttpURLConnection c = (HttpURLConnection) new URL(url()).openConnection();
        BufferedReader br = null;
        StringBuilder all = new StringBuilder();
        int done = 0;
        try {
            c.setRequestMethod("POST");
            c.setConnectTimeout(8000);
            c.setReadTimeout(60000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("Accept", "text/event-stream");
            String key = Prefs.str(ctx, "key", "").trim();
            if (!key.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + key);
            OutputStream os = c.getOutputStream();
            os.write(body.toString().getBytes("UTF-8"));
            os.close();
            if (c.getResponseCode() >= 400) throw new IOException("HTTP " + c.getResponseCode());
            br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) {
                if (!line.startsWith("data:")) continue;
                String data = line.substring(5).trim();
                if (data.equals("[DONE]")) break;
                if (data.isEmpty()) continue;
                String piece = "";
                try {
                    JSONArray ch = new JSONObject(data).optJSONArray("choices");
                    if (ch != null && ch.length() > 0) {
                        JSONObject d = ch.getJSONObject(0).optJSONObject("delta");
                        if (d != null && !d.isNull("content")) piece = d.optString("content", "");
                    }
                } catch (Exception ignored) { }
                if (piece.isEmpty()) continue;
                all.append(piece);
                done = flush(visible(all.toString()), done, false, sink);
            }
        } finally {
            if (br != null) {
                try {
                    br.close();
                } catch (IOException ignored) { }
            }
            c.disconnect();
        }
        String vis = visible(all.toString());
        if (vis.trim().isEmpty()) throw new IOException("resposta vazia");
        flush(vis, done, true, sink);
        remember(userText, vis.trim());
        Reply r = R(vis.trim());
        r.spoken = true;
        return r;
    }

    private static String visible(String s) {
        s = s.replaceAll("(?s)<think>.*?</think>", "");
        int o = s.indexOf("<think>");
        if (o >= 0) s = s.substring(0, o);
        return s;
    }

    /** Entrega ao Sink cada frase completa que já chegou. Retorna até onde já entregou. */
    private static int flush(String vis, int from, boolean last, Sink sink) {
        int i = from;
        if (i > vis.length()) i = vis.length();
        while (true) {
            int cut = -1;
            for (int k = i; k < vis.length(); k++) {
                char ch = vis.charAt(k);
                boolean end = ch == '.' || ch == '!' || ch == '?' || ch == '\n' || ch == '…';
                if (end && k - i >= 24) {
                    boolean atEnd = k + 1 >= vis.length();
                    if (atEnd ? last : Character.isWhitespace(vis.charAt(k + 1))) {
                        cut = k + 1;
                        break;
                    }
                }
            }
            if (cut < 0) break;
            String s = vis.substring(i, cut).trim();
            i = cut;
            if (!s.isEmpty()) sink.onSentence(s);
        }
        if (last && i < vis.length()) {
            String s = vis.substring(i).trim();
            if (!s.isEmpty()) sink.onSentence(s);
            i = vis.length();
        }
        return i;
    }

    // ----- ferramentas -----

    private String runTool(String name, String argsJson) {
        JSONObject a;
        try {
            a = new JSONObject(argsJson);
        } catch (Exception e) {
            a = new JSONObject();
        }
        try {
            switch (name) {
                case "executar_jarvin":
                    return runModule(a.optString("comando", ""));
                case "abrir_app": {
                    AppIndex.App app = AppIndex.find(ctx, a.optString("nome", ""));
                    if (app == null) return "Não achei esse app.";
                    AppIndex.launch(ctx, app.pkg);
                    return "Abrindo " + app.label + ".";
                }
                case "enviar_mensagem":
                    return Messenger.send(ctx, a.optString("contato", ""), a.optString("texto", ""), a.optString("canal", "whatsapp"));
                case "tocar_musica": {
                    String q = a.optString("consulta", "");
                    if (!q.trim().isEmpty()) return playMusic(q).text;
                    String lib = Text.norm(a.optString("biblioteca", ""));
                    int k = lib.startsWith("fav") ? 1 : lib.startsWith("norm") ? 2 : lib.startsWith("tod") ? 3 : 1;
                    return musicList(k).text;
                }
                case "controle_musica":
                    return musicControl(a.optString("acao", ""));
                case "pesquisar_web": {
                    String q = a.optString("consulta", "");
                    String tipo = Text.norm(a.optString("tipo", "tudo"));
                    String tab = tipo.startsWith("imag") ? "images" : tipo.startsWith("vid") ? "videos" : tipo.startsWith("site") ? "sites" : "all";
                    toolSearchQ = q;
                    toolSearchTab = tab;
                    Search.Result res = Search.start(ctx, q);
                    String s = Text.forSpeech(Search.awaitText(res, 3500), 500);
                    return "Os resultados (texto, sites, imagens e vídeos) já estão na tela do usuário. "
                            + (s.isEmpty() ? "Não há resumo em texto." : "Resumo encontrado: " + s);
                }
                case "bluetooth": {
                    String acao = a.optString("acao", "conectar");
                    if (acao.equals("listar")) return Bluetooth.list(ctx);
                    return Bluetooth.connect(ctx, a.optString("nome", ""), !acao.equals("desconectar"));
                }
                case "mensagem_chatgpt":
                    return Messenger.sendToChatGpt(ctx, a.optString("texto", ""), Prefs.bool(ctx, "speak_chatgpt", true));
                case "ler_mensagens":
                    return Inbox.readUnread();
                case "responder_mensagem":
                    return Inbox.reply(ctx, a.optString("contato", ""), a.optString("texto", ""));
                case "resumo_do_dia":
                    return Briefing.build(ctx);
                default:
                    return "Ferramenta desconhecida.";
            }
        } catch (Exception e) {
            return "Erro: " + e.getMessage();
        }
    }

    // ---------------------------------------------------------------------
    // Análise de imagem / PDF / documento
    // ---------------------------------------------------------------------

    private String analyze(Attachment att, String question) throws Exception {
        if (Prefs.str(ctx, "server", "").trim().isEmpty()) {
            return "Para analisar arquivos preciso do servidor de IA configurado nas configurações.";
        }
        StringBuilder q = new StringBuilder(question);
        if (att.text != null) {
            q.append("\n\nConteúdo do ").append(att.kind).append(" '").append(att.name).append("':\n").append(att.text);
        }
        JSONArray parts = new JSONArray();
        parts.put(new JSONObject().put("type", "text").put("text", q.toString()));
        for (String u : att.images) {
            parts.put(new JSONObject().put("type", "image_url").put("image_url", new JSONObject().put("url", u)));
        }
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", SYSTEM));
        msgs.put(new JSONObject().put("role", "user").put("content", parts));
        JSONObject body = new JSONObject();
        body.put("model", model());
        body.put("messages", msgs);
        body.put("temperature", 0.3);
        body.put("max_tokens", 500);
        JSONObject resp = new JSONObject(Net.postJson(url(), body.toString(), Prefs.str(ctx, "key", "").trim(), 180000));
        JSONObject msg = resp.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
        String c = stripThink(msg.isNull("content") ? "" : msg.optString("content", ""));
        remember(question + " [arquivo: " + att.name + "]", c);
        return c.isEmpty() ? "Não consegui analisar esse arquivo." : c;
    }
}
