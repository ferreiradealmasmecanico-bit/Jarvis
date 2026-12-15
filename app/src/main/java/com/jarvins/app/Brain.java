package com.jarvins.app;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decide o que fazer com o que o usuário falou:
 * 1) pedidos simples (música, abrir app, mensagem, pesquisa, hora) são resolvidos aqui mesmo, rápido e offline;
 * 2) o resto vai para a IA do servidor (com ferramentas: módulo Magisk, apps, mensagens, música, pesquisa);
 * 3) sem servidor ou sem internet, vai direto para o módulo Jarvin (root).
 * Devolve sempre uma frase curta para ser FALADA.
 */
final class Brain {
    private interface Act { String run(); }

    private static final String SYSTEM = "Você é o Jarvins, assistente de voz pessoal no celular do usuário. "
            + "Responda SEMPRE em português do Brasil, em frases curtas e naturais, pensadas para serem faladas em voz alta: "
            + "sem markdown, sem listas, sem emojis, sem links e sem símbolos. "
            + "Quando o usuário pedir uma ação no aparelho, use as ferramentas. "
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
    private static final Pattern P_BT_ON = Pattern.compile(
            "^(?:conectar|conecta|conecte)\\s+(?:no |na |nos |nas |ao |a |o |com o |com a |com |meu |minha |meus |minhas )*(.+)$");
    private static final Pattern P_BT_OFF = Pattern.compile(
            "^(?:desconectar|desconecta|desconecte)\\s+(?:do |da |dos |das |de |o |a |meu |minha |meus |minhas )*(.+)$");
    private static final Pattern P_BT_LIST = Pattern.compile(
            "^(?:quais|qual|lista|listar|liste|mostre|me diga|diga)(?: os| as| meus| minhas)* (?:aparelhos|dispositivos|fones)(?: bluetooth)?(?: pareados?| conectados?)?$");
    private static final Pattern P_OPEN = Pattern.compile(
            "^(?:abrir|abra|abre|abri|inicie|iniciar|execute|executar|lance|lancar)\\s+(?:o |a |os |as |um |uma )?(?:aplicativo |app |aplicacao )?(.+)$");
    private static final Pattern P_SEARCH = Pattern.compile(
            "^(?:pesquis[a-z]*|procur[a-z]*|busc[a-z]*)\\s+(?:na internet |no google |na web |online )?(?:sobre |por |pelo |pela |a respeito de )?(.+)$");
    private static final Pattern P_PLAY = Pattern.compile(
            "^(?:tocar|toca|toque|coloca|colocar|coloque|poe|bota|botar|reproduzir|reproduza)\\s+(?:a |o |as |os )?"
                    + "(?:musica |cancao |faixa |album |banda |cantor |cantora )?(.+)$");
    private static final Pattern P_VOL = Pattern.compile(
            "^(?:colocar |coloque |ajustar |ajuste )?(?:o )?volume (?:em |para |no )?(\\d{1,3})(?: por cento)?$");

    private static Brain inst;

    static synchronized Brain get(Context c) {
        if (inst == null) inst = new Brain(c.getApplicationContext());
        return inst;
    }

    private final Context ctx;
    private volatile Attachment pending;
    private Act confirmAct;
    private long confirmUntil;
    private String needConfirm;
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

    // =====================================================================

    String handle(String raw) {
        String t = Text.norm(raw);
        if (t.isEmpty()) return null;
        try {
            if (confirmAct != null) {
                Act a = confirmAct;
                confirmAct = null;
                if (System.currentTimeMillis() < confirmUntil
                        && t.matches("^(sim|confirmo|confirmado|confirmar|pode|pode sim|claro|isso|isso mesmo|positivo|manda ver)( .*)?$")) {
                    return a.run();
                }
                return "Cancelei.";
            }
            Attachment att = pending;
            if (att != null) {
                pending = null;
                return analyze(att, raw);
            }
            String r = local(raw, t);
            if (r != null) return r;
            return ai(raw);
        } catch (IOException e) {
            return "Não consegui falar com a IA agora. Confira a internet e o servidor nas configurações.";
        } catch (Exception e) {
            return "Tive um problema ao fazer isso.";
        }
    }

    // ---------------------------------------------------------------------
    // Pedidos simples (offline)
    // ---------------------------------------------------------------------

    private String local(String raw, String t) {
        MusicPlayer mu = MusicPlayer.get(ctx);
        Matcher m;

        if (t.matches("^(que horas sao|que horas e|qual a hora|qual e a hora|me diga as horas|horas)$")) {
            return horaFalada();
        }
        if (t.matches("^(bom dia|boa tarde|boa noite)( jarvin| jarvis| jarvins)?$")
                || t.matches("^(resumo do dia|meu resumo|me atualize|me atualiza|o que tem pra hoje|o que tem para hoje)$")) {
            return Briefing.build(ctx);
        }
        if (t.matches("^(ola|oi|e ai)( jarvin| jarvis| jarvins)?$")) {
            return horaFalada() + " Em que posso ajudar?";
        }

        // ----- música -----
        if (t.matches("^(pausar|pausa|pause|parar|para|pare)( a| o)?( musica| som| tudo| de tocar)?$")) {
            if (!mu.isPlaying()) return "Não tem nada tocando.";
            mu.pause();
            return "Pausado.";
        }
        if (t.matches("^(continuar|continua|continue|retomar|retome|despausar|volta a tocar|voltar a tocar)( a| o)?( musica| som)?$")) {
            mu.resume();
            return "Continuando.";
        }
        if (t.matches(".*\\b(proxima|proximo|pular|pula|passa|passar|avancar)\\b.*") && (t.contains("musica") || t.length() < 16)) {
            if (!mu.hasQueue()) return "Não tem música tocando.";
            mu.next();
            return "Próxima.";
        }
        if (t.matches(".*\\b(anterior|volta a musica|voltar musica|volte a musica)\\b.*")) {
            if (!mu.hasQueue()) return "Não tem música tocando.";
            mu.prev();
            return "Voltando.";
        }
        if (t.matches("^(o que esta tocando|qual musica e essa|que musica e essa|qual essa musica)$")) {
            String n = mu.nowPlaying();
            return n.isEmpty() ? "Não tem nada tocando." : "Está tocando " + n + ".";
        }
        if (t.matches("^(tocar|toca|toque|coloca|colocar|coloque|poe|bota|botar|reproduzir|reproduza|ligar|liga)( as| a| o| minhas| meu| meus| uma| umas| um| algo)*( musicas?| som)?"
                + "( favoritas?| favoritos?| minhas| minha| preferidas?)?( aleatorias?)?$")) {
            return playMusic("");
        }
        m = P_VOL.matcher(t);
        if (m.matches()) {
            int pct = Math.max(0, Math.min(100, Integer.parseInt(m.group(1))));
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * pct / 100f), 0);
            return "Volume em " + pct + " por cento.";
        }
        if (t.matches("^(aumentar|aumenta|aumente|subir|sobe|suba|mais)( o)? volume$")) {
            adjustVolume(true);
            return "Aumentei o volume.";
        }
        if (t.matches("^(diminuir|diminui|diminua|abaixar|abaixa|abaixe|baixar|baixa|baixe|menos)( o)? volume$")) {
            adjustVolume(false);
            return "Diminuí o volume.";
        }
        m = P_PLAY.matcher(t);
        if (m.matches() && !t.startsWith("toque no") && !t.startsWith("toque na")) {
            return playMusic(m.group(1));
        }

        // ----- Bluetooth -----
        if (P_BT_LIST.matcher(t).matches()) return Bluetooth.list(ctx);
        m = P_BT_ON.matcher(t);
        if (m.matches() && !notBluetooth(m.group(1))) return Bluetooth.connect(ctx, btName(m.group(1)), true);
        m = P_BT_OFF.matcher(t);
        if (m.matches() && !notBluetooth(m.group(1))) return Bluetooth.connect(ctx, btName(m.group(1)), false);

        // ----- mensagem para o app do ChatGPT -----
        m = P_GPT.matcher(raw.trim());
        if (m.find()) {
            return Messenger.sendToChatGpt(ctx, m.group(1).trim());
        }

        // ----- mensagem -----
        m = P_MSG.matcher(raw.trim());
        if (m.find()) {
            String name = m.group(1).trim().replaceAll("(?i)^(o|a|os|as|meu|minha)\\s+", "");
            String body = m.group(2).trim();
            String channel = raw.toLowerCase().contains("sms") ? "sms" : "whatsapp";
            return Messenger.send(ctx, name, body, channel);
        }

        // ----- abrir app -----
        m = P_OPEN.matcher(t);
        if (m.matches()) {
            String alvo = m.group(1);
            if (!alvo.matches("^(arquivo|pasta|foto|fotos|video|videos|documento|documentos).*")) {
                AppIndex.App app = AppIndex.find(ctx, alvo);
                if (app != null) {
                    AppIndex.launch(ctx, app.pkg);
                    return "Abrindo " + app.label + ".";
                }
            }
        }

        // ----- pesquisa -----
        m = P_SEARCH.matcher(t);
        if (m.matches()) {
            String q = m.group(1);
            if (!q.matches("^(no celular|no aparelho|arquivos?|meus? |minhas? ).*")) {
                return webSearch(q);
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

    private String playMusic(String query) {
        MusicPlayer mu = MusicPlayer.get(ctx);
        String q = Text.norm(query);
        if (q.isEmpty() || q.matches("^(musica|musicas|som|algo|alguma coisa|uma musica)$")) {
            return mu.playFavorites(true) ? "Tocando suas músicas favoritas."
                    : "Você ainda não escolheu músicas favoritas. Abra as configurações do Jarvins para escolher.";
        }
        String t = mu.playQuery(query);
        return t == null ? "Não achei " + query + " nas músicas do celular." : "Tocando " + t + ".";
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

    private String webSearch(String q) {
        if (Root.available()) {
            String out = Root.jarvin("pesquise " + q, 120);
            if (out != null && !out.contains("MODULO_AUSENTE")) {
                String s = Text.forSpeech(out, 700);
                if (!s.isEmpty()) return s;
            }
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return "Abri a pesquisa sobre " + q + " no navegador.";
        } catch (Exception e) {
            return "Não consegui pesquisar agora.";
        }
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
    // IA do servidor (compatível com /v1/chat/completions) com ferramentas
    // ---------------------------------------------------------------------

    private String ai(String raw) throws Exception {
        String server = Prefs.str(ctx, "server", "").trim();
        if (!server.isEmpty()) {
            try {
                return chat(raw);
            } catch (IOException e) {
                if (Root.available()) return moduleText(raw, 600);
                throw e;
            }
        }
        if (Root.available()) return moduleText(raw, 600);
        return "Configure o servidor de IA nas configurações, ou ative o root para eu usar o módulo.";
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
            while (hist.size() > 12) hist.remove(0);
        }
    }

    private String chat(String text) throws Exception {
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", SYSTEM));
        synchronized (hist) {
            for (String[] h : hist) msgs.put(new JSONObject().put("role", h[0]).put("content", h[1]));
        }
        msgs.put(new JSONObject().put("role", "user").put("content", text));
        needConfirm = null;
        String key = Prefs.str(ctx, "key", "").trim();
        for (int step = 0; step < 5; step++) {
            JSONObject body = new JSONObject();
            body.put("model", model());
            body.put("messages", msgs);
            body.put("tools", tools());
            body.put("tool_choice", "auto");
            body.put("temperature", 0.4);
            JSONObject resp = new JSONObject(Net.postJson(url(), body.toString(), key, 120000));
            JSONObject msg = resp.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
            JSONArray calls = msg.optJSONArray("tool_calls");
            if (calls == null || calls.length() == 0) {
                String c = msg.isNull("content") ? "" : msg.optString("content", "");
                c = c.replaceAll("(?s)<think>.*?</think>", "").trim();
                remember(text, c);
                return c.isEmpty() ? "Pronto." : c;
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
                return q;
            }
        }
        return "Executei o que você pediu.";
    }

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
                case "tocar_musica":
                    return playMusic(a.optString("consulta", ""));
                case "controle_musica":
                    return musicControl(a.optString("acao", ""));
                case "pesquisar_web":
                    return webSearch(a.optString("consulta", ""));
                case "bluetooth": {
                    String acao = a.optString("acao", "conectar");
                    if (acao.equals("listar")) return Bluetooth.list(ctx);
                    return Bluetooth.connect(ctx, a.optString("nome", ""), !acao.equals("desconectar"));
                }
                case "mensagem_chatgpt":
                    return Messenger.sendToChatGpt(ctx, a.optString("texto", ""));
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
        JSONObject resp = new JSONObject(Net.postJson(url(), body.toString(), Prefs.str(ctx, "key", "").trim(), 180000));
        JSONObject msg = resp.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
        String c = msg.isNull("content") ? "" : msg.optString("content", "");
        c = c.replaceAll("(?s)<think>.*?</think>", "").trim();
        remember(question + " [arquivo: " + att.name + "]", c);
        return c.isEmpty() ? "Não consegui analisar esse arquivo." : c;
    }
}
