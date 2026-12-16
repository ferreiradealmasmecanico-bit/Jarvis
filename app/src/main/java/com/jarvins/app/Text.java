package com.jarvins.app;

import java.text.Normalizer;
import java.util.Locale;

final class Text {
    private Text() {}

    /** minúsculas, sem acento, só letras/números e espaços simples. */
    static String norm(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.getType(c) == Character.NON_SPACING_MARK) continue;
            if (Character.isLetterOrDigit(c)) sb.append(c);
            else sb.append(' ');
        }
        return sb.toString().trim().replaceAll("\\s+", " ");
    }

    static int lev(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    /** Chave fonética simples do português: junta letras que soam parecido (ch/x/j, c/k/qu, s/z...). */
    static String phon(String s) {
        String x = s.replace(" ", "");
        x = x.replace("ch", "j").replace("sh", "j").replace("x", "j").replace("ph", "f")
                .replace("qu", "k").replace("ck", "k").replace("ss", "s").replace("rr", "r");
        StringBuilder sb = new StringBuilder(x.length());
        for (int i = 0; i < x.length(); i++) {
            char c = x.charAt(i);
            char nx = i + 1 < x.length() ? x.charAt(i + 1) : ' ';
            if (c == 'h') continue;
            if (c == 'c') c = (nx == 'e' || nx == 'i') ? 's' : 'k';
            else if (c == 'g' && (nx == 'e' || nx == 'i')) c = 'j';
            else if (c == 'y') c = 'i';
            else if (c == 'z') c = 's';
            else if (c == 'w') c = 'v';
            else if (c == 'm' && i == x.length() - 1) c = 'n';
            sb.append(c);
        }
        return sb.toString();
    }

    /** Compara uma palavra ouvida com a palavra de ativação (tolera erro de reconhecimento e sotaque). */
    static boolean wakeMatch(String heard, String wake) {
        if (heard == null || wake == null || heard.isEmpty() || wake.isEmpty()) return false;
        if (heard.equals(wake)) return true;
        String a = phon(heard);
        String b = phon(wake);
        if (a.equals(b)) return true;
        if (a.length() < 4 || b.length() < 4) return false;
        if (Math.abs(a.length() - b.length()) > 1) return false;
        return lev(a, b) <= 1;
    }

    /** Limpa o texto para ser falado: sem ANSI, markdown, links, emojis, e curto. */
    static String forSpeech(String s, int max) {
        if (s == null) return "";
        s = s.replaceAll("\u001B\\[[0-9;?]*[A-Za-z]", "");
        s = s.replaceAll("\\[([^\\]]+)\\]\\((https?://[^)]+)\\)", "$1");
        s = s.replaceAll("(?s)<think>.*?</think>", " ");
        s = s.replaceAll("https?://\\S+", " ");
        s = s.replaceAll("[`*_#>|~]", " ");
        s = s.replaceAll("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{FE00}-\\x{FE0F}\\x{200D}\\x{2190}-\\x{21FF}\\x{2500}-\\x{257F}]", " ");
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\n') sb.append(". ");
            else if (c < 32) sb.append(' ');
            else sb.append(c);
        }
        s = sb.toString().replaceAll("\\.\\s*\\.", ".").replaceAll("\\s+", " ").trim();
        if (s.length() > max) {
            int cut = s.lastIndexOf(". ", max);
            if (cut < max / 3) cut = max;
            s = s.substring(0, Math.min(cut + 1, s.length())).trim();
        }
        return s;
    }
}
