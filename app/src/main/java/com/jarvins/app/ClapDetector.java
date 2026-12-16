package com.jarvins.app;

/**
 * Detecta palmas pelo SOM (PCM 16 kHz, 16 bits, mono) — não depende de a pessoa falar nada.
 * Uma palma é um estalo curto e forte: o volume sobe de repente bem acima do barulho de fundo.
 * O tempo é medido pelas próprias amostras de áudio, então não sofre com atrasos de leitura.
 */
final class ClapDetector {
    private static final int FRAME = 160;          // 10 ms a 16 kHz
    private final double ratio;                    // quantas vezes acima do ruído de fundo
    private final int minPeak;                     // pico mínimo absoluto
    private final int needed;                      // quantas palmas seguidas (1 a 3)

    private double floor = 120;                    // ruído de fundo (média lenta)
    private double prevRms = 0;
    private long samples = 0;
    private long lastOnset = -100000;
    private long lastClap = -100000;
    private long cooldownUntil = 0;
    private int count = 0;
    private int loudRun = 0;

    volatile int singles = 0;                      // batidas fortes percebidas (para o teste de audição)

    /** @param sens sensibilidade de 1 (pouca) a 10 (muita) */
    ClapDetector(int sens, int needed) {
        int s = Math.max(1, Math.min(10, sens));
        double t = (s - 1) / 9.0;
        this.ratio = 10.0 - 7.0 * t;               // sens 10 -> 3x ; sens 1 -> 10x
        this.minPeak = (int) (9000 - 7800 * t);    // sens 10 -> 1200 ; sens 1 -> 9000
        this.needed = Math.max(1, Math.min(3, needed));
    }

    /** @return true quando completou o número de palmas pedido. */
    boolean feed(byte[] b, int n) {
        boolean trig = false;
        int frames = (n / 2) / FRAME;
        for (int f = 0; f < frames; f++) {
            int o = f * FRAME * 2;
            double sum = 0;
            int pk = 0;
            for (int i = 0; i < FRAME; i++) {
                int v = (short) ((b[o + 2 * i] & 0xff) | (b[o + 2 * i + 1] << 8));
                int a = v < 0 ? -v : v;
                if (a > pk) pk = a;
                sum += (double) v * v;
            }
            double rms = Math.sqrt(sum / FRAME);
            long t = (samples + (long) f * FRAME) / 16;   // milissegundos

            boolean loud = rms > floor * ratio && pk > minPeak;
            boolean onset = loud && rms > prevRms * 1.6 + 50;

            if (loud) {
                loudRun++;
                if (loudRun > 150) floor = floor * 0.9 + rms * 0.1;   // barulho contínuo: o fundo subiu
            } else {
                loudRun = 0;
                floor = Math.max(60, floor * 0.995 + rms * 0.005);
            }

            if (onset && t - lastOnset > 90) {
                lastOnset = t;
                singles++;
                if (t >= cooldownUntil) {
                    if (count > 0 && t - lastClap > 900) count = 0;
                    if (count == 0 || t - lastClap >= 140) {
                        count++;
                        lastClap = t;
                        if (count >= needed) {
                            count = 0;
                            cooldownUntil = t + 1500;
                            trig = true;
                        }
                    }
                }
            }
            prevRms = rms;
        }
        samples += n / 2;
        return trig;
    }
}
