package com.jarvins.app;

/** Detecta duas palmas seguidas (PCM 16 kHz, 16 bits, mono). */
final class ClapDetector {
    private final double threshold;
    private double floor = 200;
    private long lastOnset = 0;
    private long firstClap = 0;

    ClapDetector(int threshold) {
        this.threshold = Math.max(1500, threshold);
    }

    /** @return true quando ouviu a segunda palma dentro da janela (150 ms a 800 ms). */
    boolean feed(byte[] b, int n, long nowMs) {
        boolean trig = false;
        for (int o = 0; o + 640 <= n; o += 640) {
            double s = 0;
            for (int i = o; i < o + 640; i += 2) {
                short v = (short) ((b[i] & 0xff) | (b[i + 1] << 8));
                s += (double) v * v;
            }
            double rms = Math.sqrt(s / 320.0);
            boolean onset = rms > threshold && rms > floor * 4.0;
            floor = floor * 0.92 + rms * 0.08;
            if (onset && nowMs - lastOnset > 120) {
                if (firstClap > 0 && nowMs - firstClap >= 150 && nowMs - firstClap <= 800) {
                    firstClap = 0;
                    trig = true;
                } else {
                    firstClap = nowMs;
                }
                lastOnset = nowMs;
            }
        }
        if (firstClap > 0 && nowMs - firstClap > 800) firstClap = 0;
        return trig;
    }
}
