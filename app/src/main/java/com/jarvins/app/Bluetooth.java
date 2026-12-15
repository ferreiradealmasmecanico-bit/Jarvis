package com.jarvins.app;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Conecta e desconecta aparelhos Bluetooth JÁ PAREADOS (fone, caixa de som, carro, teclado) pelo nome.
 * Usa os perfis de áudio (A2DP/HEADSET) e de teclado/mouse (HID). O pareamento inicial é feito nas configurações do celular.
 * O Android não expõe "connect" publicamente; aqui é chamado por reflexão, o que funciona no Android 11 (app com targetSdk 30).
 */
final class Bluetooth {
    private Bluetooth() {}

    private static BluetoothAdapter adapter() {
        try {
            return BluetoothAdapter.getDefaultAdapter();
        } catch (Exception e) {
            return null;
        }
    }

    private static List<BluetoothDevice> bonded(BluetoothAdapter a) {
        List<BluetoothDevice> out = new ArrayList<>();
        try {
            Set<BluetoothDevice> s = a.getBondedDevices();
            if (s != null) out.addAll(s);
        } catch (SecurityException ignored) { }
        return out;
    }

    private static String nameOf(BluetoothDevice d) {
        String n = null;
        try {
            n = d.getName();
        } catch (SecurityException ignored) { }
        return n == null || n.isEmpty() ? d.getAddress() : n;
    }

    private static boolean ensureOn(BluetoothAdapter a) {
        if (a.isEnabled()) return true;
        try {
            a.enable();
        } catch (Exception ignored) { }
        if (!a.isEnabled() && Root.available()) Root.run("svc bluetooth enable", 10);
        for (int i = 0; i < 28 && !a.isEnabled(); i++) sleep(250);
        if (a.isEnabled()) sleep(1200);
        return a.isEnabled();
    }

    /** Frase com os aparelhos pareados. */
    static String list(Context c) {
        BluetoothAdapter a = adapter();
        if (a == null) return "Este aparelho não tem Bluetooth.";
        if (!ensureOn(a)) return "Não consegui ligar o Bluetooth.";
        List<BluetoothDevice> l = bonded(a);
        if (l.isEmpty()) return "Você não tem aparelhos Bluetooth pareados. Pareie primeiro nas configurações do celular.";
        StringBuilder sb = new StringBuilder("Aparelhos pareados: ");
        for (int i = 0; i < Math.min(8, l.size()); i++) sb.append(i > 0 ? ", " : "").append(nameOf(l.get(i)));
        return sb.append('.').toString();
    }

    /** @param query nome (ou parte do nome); vazio = o único pareado. */
    static String connect(Context c, String query, boolean on) {
        BluetoothAdapter a = adapter();
        if (a == null) return "Este aparelho não tem Bluetooth.";
        if (!ensureOn(a)) return "Não consegui ligar o Bluetooth.";
        List<BluetoothDevice> all = bonded(a);
        if (all.isEmpty()) return "Você não tem aparelhos Bluetooth pareados. Pareie primeiro nas configurações do celular.";

        String q = Text.norm(query);
        BluetoothDevice target = null;
        if (q.isEmpty()) {
            if (all.size() == 1) target = all.get(0);
            else return "Qual aparelho? " + list(c);
        } else {
            int best = 0;
            String[] words = q.split(" ");
            for (BluetoothDevice d : all) {
                String n = Text.norm(nameOf(d));
                int s = 0;
                if (n.equals(q)) s = 100;
                else if (n.startsWith(q)) s = 80;
                else if (n.contains(q)) s = 60;
                else {
                    boolean allw = true;
                    for (String w : words) {
                        if (!n.contains(w)) { allw = false; break; }
                    }
                    if (allw) s = 40;
                }
                if (s > best) {
                    best = s;
                    target = d;
                }
            }
            if (target == null) return "Não achei " + query + " entre os aparelhos pareados. " + list(c);
        }

        String nome = nameOf(target);
        boolean any = false;
        for (int p : profilesFor(target)) {
            if (act(c, a, target, p, on)) any = true;
        }
        if (on) {
            return any ? "Conectado em " + nome + "."
                    : "Não consegui conectar em " + nome + ". Confira se ele está ligado e por perto.";
        }
        return any ? "Desconectei de " + nome + "." : "Não consegui desconectar de " + nome + ".";
    }

    /** Perfis a tentar: 2 = A2DP (música), 1 = HEADSET (chamadas), 4 = HID (teclado/mouse). */
    private static int[] profilesFor(BluetoothDevice d) {
        int major = BluetoothClass.Device.Major.UNCATEGORIZED;
        try {
            BluetoothClass bc = d.getBluetoothClass();
            if (bc != null) major = bc.getMajorDeviceClass();
        } catch (Exception ignored) { }
        if (major == BluetoothClass.Device.Major.PERIPHERAL) return new int[]{4};
        if (major == BluetoothClass.Device.Major.AUDIO_VIDEO) return new int[]{2, 1};
        return new int[]{2, 1, 4};
    }

    private static boolean act(Context c, BluetoothAdapter a, BluetoothDevice d, int profile, boolean on) {
        final BluetoothProfile[] holder = new BluetoothProfile[1];
        final CountDownLatch l = new CountDownLatch(1);
        boolean ok;
        try {
            ok = a.getProfileProxy(c.getApplicationContext(), new BluetoothProfile.ServiceListener() {
                @Override public void onServiceConnected(int p, BluetoothProfile proxy) {
                    holder[0] = proxy;
                    l.countDown();
                }
                @Override public void onServiceDisconnected(int p) { }
            }, profile);
        } catch (Throwable t) {
            return false;
        }
        if (!ok) return false;
        try {
            l.await(4, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) { }
        BluetoothProfile px = holder[0];
        if (px == null) return false;
        try {
            int want = on ? BluetoothProfile.STATE_CONNECTED : BluetoothProfile.STATE_DISCONNECTED;
            if (px.getConnectionState(d) == want) return true;
            Method m = px.getClass().getMethod(on ? "connect" : "disconnect", BluetoothDevice.class);
            m.setAccessible(true);
            m.invoke(px, d);
            for (int i = 0; i < 32; i++) {
                sleep(250);
                if (px.getConnectionState(d) == want) return true;
            }
            return false;
        } catch (Throwable t) {
            return false;
        } finally {
            try {
                a.closeProfileProxy(profile, px);
            } catch (Throwable ignored) { }
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) { }
    }
}
