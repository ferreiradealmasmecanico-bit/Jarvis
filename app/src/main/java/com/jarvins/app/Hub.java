package com.jarvins.app;

/** Estado compartilhado entre serviço de voz e telas (a bolha e o teste de audição leem daqui). */
final class Hub {
    private Hub() {}

    static final int IDLE = 0;
    static final int LISTENING = 1;
    static final int THINKING = 2;
    static final int SPEAKING = 3;

    static volatile int state = IDLE;
    static volatile float level = 0f;
    static volatile boolean uiVisible = false;

    // ---- diagnóstico da audição (mostrado em Configurações > Teste de audição) ----
    static volatile int micPeak = 0;          // pico do último trecho de áudio (0 a 32767)
    static volatile boolean micSilent = false; // o microfone está entregando silêncio total
    static volatile String micState = "";
    static volatile String heard = "";        // última coisa que o reconhecimento offline entendeu
    static volatile int claps = 0;            // palmas (sequências completas) detectadas
    static volatile int hits = 0;             // batidas/estalos isolados percebidos
    static volatile int wakes = 0;            // vezes que ouviu a palavra de ativação
}
