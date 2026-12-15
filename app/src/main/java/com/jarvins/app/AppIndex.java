package com.jarvins.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Lista de apps instalados: abrir qualquer app pelo nome e entregar a lista (apps.tsv) para o módulo Magisk. */
final class AppIndex {
    private AppIndex() {}

    static final class App {
        String label;
        String pkg;
        String norm;
    }

    private static final Map<String, String> ALIAS = new HashMap<>();
    static {
        ALIAS.put("zap", "whatsapp");
        ALIAS.put("zap zap", "whatsapp");
        ALIAS.put("whats", "whatsapp");
        ALIAS.put("insta", "instagram");
        ALIAS.put("face", "facebook");
        ALIAS.put("navegador", "chrome");
        ALIAS.put("internet", "chrome");
        ALIAS.put("loja", "play store");
        ALIAS.put("playstore", "play store");
        ALIAS.put("mapa", "maps");
        ALIAS.put("mapas", "maps");
        ALIAS.put("tik tok", "tiktok");
        ALIAS.put("youtube musica", "youtube music");
    }

    static List<App> list(Context c) {
        List<App> out = new ArrayList<>();
        try {
            PackageManager pm = c.getPackageManager();
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo ri : pm.queryIntentActivities(i, 0)) {
                App a = new App();
                a.label = String.valueOf(ri.loadLabel(pm));
                a.pkg = ri.activityInfo.packageName;
                a.norm = Text.norm(a.label);
                out.add(a);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static App find(Context c, String query) {
        String q = Text.norm(query);
        if (q.isEmpty()) return null;
        String al = ALIAS.get(q);
        if (al != null) q = al;
        App best = null;
        int bestScore = 0;
        String[] words = q.split(" ");
        for (App a : list(c)) {
            int s = 0;
            if (a.norm.equals(q)) s = 100;
            else if (a.norm.startsWith(q)) s = 80;
            else if (a.norm.contains(q)) s = 60;
            else {
                boolean all = true;
                for (String w : words) {
                    if (!a.norm.contains(w)) { all = false; break; }
                }
                if (all) s = 40;
            }
            if (s > 0 && (s > bestScore || (s == bestScore && best != null && a.label.length() < best.label.length()))) {
                best = a;
                bestScore = s;
            }
        }
        return best;
    }

    static boolean isInstalled(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Abre o app: pela própria tela se estiver na frente; por root (monkey) se estiver em segundo plano. */
    static void launch(Context c, String pkg) {
        try {
            Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
            }
        } catch (Exception ignored) { }
        if (!Hub.uiVisible && Root.available()) {
            Root.run("monkey -p " + Root.sq(pkg) + " -c android.intent.category.LAUNCHER 1", 15);
        }
    }

    /** Grava nome<TAB>pacote<TAB>nome sem acento em /data/adb/jarvin/apps.tsv (o módulo usa para achar apps). */
    static void exportForModule(Context c) {
        try {
            if (!Root.available()) return;
            File f = new File(c.getFilesDir(), "apps.tsv");
            FileWriter w = new FileWriter(f);
            for (App a : list(c)) {
                w.write(a.label.replace('\t', ' ') + "\t" + a.pkg + "\t" + a.norm + "\n");
            }
            w.close();
            Root.run("mkdir -p /data/adb/jarvin && cp " + Root.sq(f.getAbsolutePath())
                    + " /data/adb/jarvin/apps.tsv && chmod 644 /data/adb/jarvin/apps.tsv", 15);
        } catch (Exception ignored) { }
    }
}
