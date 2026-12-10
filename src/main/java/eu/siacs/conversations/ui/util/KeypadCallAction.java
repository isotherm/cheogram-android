package eu.siacs.conversations.ui.util;

import eu.siacs.conversations.xmpp.jingle.RtpEndUserState;

/** Call-key policy shared by handsets, independent of call-screen button visibility. */
public enum KeypadCallAction {
    NONE,
    ANSWER,
    REJECT,
    HANG_UP,
    CLOSE;

    public static KeypadCallAction forSleep(
            boolean interactive, boolean keypad, boolean fallback, RtpEndUserState state) {
        if (interactive || !keypad || !fallback) return NONE;
        final var action = forCallKey(false, state);
        return action == REJECT || action == HANG_UP ? action : NONE;
    }

    public static KeypadCallAction forCallKey(boolean green, RtpEndUserState state) {
        if (state == null) return NONE;
        if (green) return state == RtpEndUserState.INCOMING_CALL ? ANSWER : NONE;
        return switch (state) {
            case INCOMING_CALL -> REJECT;
            case FINDING_DEVICE,
                            RINGING,
                            ACCEPTING_CALL,
                            CONNECTING,
                            CONNECTED,
                            RECONNECTING,
                            INCOMING_CONTENT_ADD ->
                    HANG_UP;
            case ENDING_CALL -> NONE;
            default -> CLOSE;
        };
    }
}
