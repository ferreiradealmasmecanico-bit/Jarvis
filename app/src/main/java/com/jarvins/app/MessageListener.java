package com.jarvins.app;

import android.app.Notification;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/** Lê as notificações de mensagens (WhatsApp, Telegram, Messenger, SMS) para o Jarvins ler e responder. */
public class MessageListener extends NotificationListenerService {
    static volatile boolean connected = false;

    private static boolean wanted(String pkg) {
        return pkg.equals("com.whatsapp") || pkg.equals("com.whatsapp.w4b") || pkg.equals("org.telegram.messenger")
                || pkg.equals("com.facebook.orca") || pkg.equals("com.google.android.apps.messaging")
                || pkg.equals("com.samsung.android.messaging");
    }

    @Override
    public void onListenerConnected() {
        connected = true;
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            String pkg = sbn.getPackageName();
            if (pkg == null || !wanted(pkg)) return;
            Notification n = sbn.getNotification();
            if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
            Bundle e = n.extras;
            if (e == null) return;
            String title = str(e.getCharSequence(Notification.EXTRA_TITLE));
            String text = str(e.getCharSequence(Notification.EXTRA_TEXT));
            String sender = title;
            Parcelable[] arr = e.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (arr != null && arr.length > 0 && arr[arr.length - 1] instanceof Bundle) {
                Bundle b = (Bundle) arr[arr.length - 1];
                String t = str(b.getCharSequence("text"));
                String s = str(b.getCharSequence("sender"));
                if (!t.isEmpty()) text = t;
                if (!s.isEmpty()) sender = s;
            }
            if (title.isEmpty() || text.isEmpty()) return;
            String low = text.toLowerCase();
            if (low.contains("verificando") || low.contains("checking for new messages")
                    || low.matches("^\\d+ (novas? )?mensage(m|ns)( de \\d+ conversas?)?$")) return;
            Notification.Action reply = null;
            if (n.actions != null) {
                for (Notification.Action a : n.actions) {
                    if (a != null && a.getRemoteInputs() != null && a.getRemoteInputs().length > 0) {
                        reply = a;
                        break;
                    }
                }
            }
            Inbox.post(pkg, title, sender, text, reply);
        } catch (Exception ignored) { }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        try {
            if (sbn == null || sbn.getPackageName() == null || !wanted(sbn.getPackageName())) return;
            Bundle e = sbn.getNotification().extras;
            if (e != null) Inbox.markRead(sbn.getPackageName(), str(e.getCharSequence(Notification.EXTRA_TITLE)));
        } catch (Exception ignored) { }
    }

    private static String str(CharSequence c) {
        return c == null ? "" : c.toString().trim();
    }
}
