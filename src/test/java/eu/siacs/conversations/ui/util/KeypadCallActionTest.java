package eu.siacs.conversations.ui.util;

import static org.junit.Assert.assertEquals;

import eu.siacs.conversations.xmpp.jingle.RtpEndUserState;

import org.junit.Test;

public class KeypadCallActionTest {
    @Test
    public void sleepFallbackIgnoresProximityAndRespectsSettings() {
        assertEquals(
                KeypadCallAction.NONE,
                KeypadCallAction.forSleep(true, true, true, RtpEndUserState.CONNECTED));
        assertEquals(
                KeypadCallAction.NONE,
                KeypadCallAction.forSleep(false, false, true, RtpEndUserState.CONNECTED));
        assertEquals(
                KeypadCallAction.NONE,
                KeypadCallAction.forSleep(false, true, false, RtpEndUserState.CONNECTED));
        assertEquals(
                KeypadCallAction.HANG_UP,
                KeypadCallAction.forSleep(false, true, true, RtpEndUserState.CONNECTED));
        assertEquals(
                KeypadCallAction.REJECT,
                KeypadCallAction.forSleep(false, true, true, RtpEndUserState.INCOMING_CALL));
        assertEquals(
                KeypadCallAction.NONE,
                KeypadCallAction.forSleep(false, true, true, RtpEndUserState.ENDED));
    }

    @Test
    public void greenOnlyAnswersAnIncomingCall() {
        for (final var state : RtpEndUserState.values()) {
            assertEquals(
                    state.name(),
                    state == RtpEndUserState.INCOMING_CALL
                            ? KeypadCallAction.ANSWER
                            : KeypadCallAction.NONE,
                    KeypadCallAction.forCallKey(true, state));
        }
    }

    @Test
    public void redRejectsIncomingAndEndsOutgoingOrConnectedCalls() {
        assertEquals(
                KeypadCallAction.REJECT,
                KeypadCallAction.forCallKey(false, RtpEndUserState.INCOMING_CALL));
        for (final var state :
                new RtpEndUserState[] {
                    RtpEndUserState.FINDING_DEVICE,
                    RtpEndUserState.RINGING,
                    RtpEndUserState.ACCEPTING_CALL,
                    RtpEndUserState.CONNECTING,
                    RtpEndUserState.CONNECTED,
                    RtpEndUserState.RECONNECTING,
                    RtpEndUserState.INCOMING_CONTENT_ADD
                }) {
            assertEquals(
                    state.name(),
                    KeypadCallAction.HANG_UP,
                    KeypadCallAction.forCallKey(false, state));
        }
    }

    @Test
    public void callKeysDoNotActBeforeSessionLookupOrDuringTermination() {
        assertEquals(KeypadCallAction.NONE, KeypadCallAction.forCallKey(true, null));
        assertEquals(KeypadCallAction.NONE, KeypadCallAction.forCallKey(false, null));
        assertEquals(
                KeypadCallAction.NONE,
                KeypadCallAction.forCallKey(false, RtpEndUserState.ENDING_CALL));
        assertEquals(
                KeypadCallAction.CLOSE, KeypadCallAction.forCallKey(false, RtpEndUserState.ENDED));
    }
}
