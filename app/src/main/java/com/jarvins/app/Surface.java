package com.jarvins.app;

import android.content.Context;
import android.content.Intent;

/** Decide onde mostrar coisas "ricas": na bolha sobre os apps (se aberta) ou em tela cheia. */
final class Surface {
    private Surface() {}

    static void showSearch(final Context c, final String query, String tabIn) {
        final String tab = tabIn == null ? "all" : tabIn;
        Overlay ov = Overlay.get(c);
        if (ov.panelVisible()) {
            ov.addSearch(query, tab);
            return;
        }
        Intent i = new Intent(c, SearchActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("q", query).putExtra("tab", tab);
        try {
            c.startActivity(i);
        } catch (Exception ignored) { }
        if (!Hub.uiVisible && Root.available()) {
            new Thread(new Runnable() {
                @Override public void run() {
                    Root.run("am start --user 0 -n com.jarvins.app/.SearchActivity --es q " + Root.sq(query)
                            + " --es tab " + Root.sq(tab), 10);
                }
            }).start();
        }
    }

    static void openUrl(Context c, String url, String title) {
        try {
            Intent i = new Intent(c, WebActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("url", url).putExtra("title", title == null ? "" : title);
            c.startActivity(i);
        } catch (Exception ignored) { }
    }

    static void openVideo(Context c, String id) {
        try {
            Intent yt = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("vnd.youtube:" + id))
                    .setPackage("com.google.android.youtube").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(yt);
        } catch (Exception e) {
            openUrl(c, "https://m.youtube.com/watch?v=" + id, "Vídeo");
        }
    }
}
