package com.jarvins.app;

import android.content.Context;
import android.content.SharedPreferences;

/** Configurações do app. Usa o mesmo arquivo "jarvins" e as chaves server/key/model do app antigo. */
final class Prefs {
    private Prefs() {}

    static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("jarvins", Context.MODE_PRIVATE);
    }

    static String str(Context c, String k, String d) {
        try {
            String v = sp(c).getString(k, d);
            return v == null ? d : v;
        } catch (ClassCastException e) {
            return d;
        }
    }

    static void putStr(Context c, String k, String v) {
        sp(c).edit().putString(k, v).apply();
    }

    static boolean bool(Context c, String k, boolean d) {
        try {
            return sp(c).getBoolean(k, d);
        } catch (ClassCastException e) {
            return d;
        }
    }

    static void putBool(Context c, String k, boolean v) {
        sp(c).edit().putBoolean(k, v).apply();
    }

    static int intv(Context c, String k, int d) {
        try {
            return Integer.parseInt(str(c, k, String.valueOf(d)).trim());
        } catch (Exception e) {
            return d;
        }
    }
}
