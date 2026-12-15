package com.jarvins.app;

/** Estado compartilhado entre serviço de voz e tela (a bolha lê daqui). */
final class Hub {
    private Hub() {}

    static final int IDLE = 0;
    static final int LISTENING = 1;
    static final int THINKING = 2;
    static final int SPEAKING = 3;

    static volatile int state = IDLE;
    static volatile float level = 0f;
    static volatile boolean uiVisible = false;
}
