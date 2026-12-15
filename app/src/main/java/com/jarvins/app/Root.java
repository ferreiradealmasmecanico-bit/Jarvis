package com.jarvins.app;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;

/** Execução de comandos como root (su) e chamadas ao módulo Magisk "jarvin". */
final class Root {
    private Root() {}

    private static volatile Boolean has = null;

    static boolean available() {
        if (has == null) {
            String o = run("id -u", 10);
            has = o != null && o.trim().equals("0");
        }
        return has;
    }

    static String sq(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** Roda um script no su e devolve a saída (stdout+stderr). Retorna null se não houver su. */
    static String run(String script, int timeoutSec) {
        Process p = null;
        try {
            p = new ProcessBuilder("su").redirectErrorStream(true).start();
            OutputStream os = p.getOutputStream();
            os.write((script + "\nexit\n").getBytes("UTF-8"));
            os.flush();
            os.close();
            final InputStream is = p.getInputStream();
            final StringBuilder sb = new StringBuilder();
            Thread t = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        byte[] b = new byte[4096];
                        int n;
                        while ((n = is.read(b)) > 0) {
                            synchronized (sb) { sb.append(new String(b, 0, n, "UTF-8")); }
                        }
                    } catch (Exception ignored) { }
                }
            });
            t.start();
            boolean done = p.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!done) p.destroyForcibly();
            t.join(1500);
            synchronized (sb) { return sb.toString(); }
        } catch (Exception e) {
            return null;
        } finally {
            if (p != null) p.destroy();
        }
    }

    /** Chama o módulo: jarvin -y <frase>. */
    static String jarvin(String phrase, int timeoutSec) {
        StringBuilder args = new StringBuilder();
        for (String w : phrase.trim().split("\\s+")) {
            if (!w.isEmpty()) args.append(' ').append(sq(w));
        }
        String script = "export SDCARD=/sdcard; J=/system/bin/jarvin; "
                + "[ -x \"$J\" ] || J=/data/adb/modules/jarvin/system/bin/jarvin; "
                + "[ -x \"$J\" ] || { echo MODULO_AUSENTE; exit 3; }; "
                + "exec \"$J\" -y" + args;
        return run(script, timeoutSec);
    }
}
