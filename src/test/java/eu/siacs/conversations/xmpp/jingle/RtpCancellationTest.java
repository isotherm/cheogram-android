package eu.siacs.conversations.xmpp.jingle;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import eu.siacs.conversations.entities.Account;
import eu.siacs.conversations.services.XmppConnectionService;
import eu.siacs.conversations.xmpp.Jid;

import org.junit.Test;

import java.util.Map;

public class RtpCancellationTest {
    private final Account account = mock(Account.class);
    private final JingleConnectionManager manager =
            new JingleConnectionManager(mock(XmppConnectionService.class));

    @SuppressWarnings("unchecked")
    private JingleRtpConnection liveCall(String peer, String session) throws Exception {
        when(account.getJid()).thenReturn(Jid.of("owner@example.com/phone"));
        when(account.getUuid()).thenReturn("account");
        final var connection = mock(JingleRtpConnection.class);
        final var id = AbstractJingleConnection.Id.of(account, Jid.of(peer), session);
        when(connection.getId()).thenReturn(id);
        final var field = JingleConnectionManager.class.getDeclaredField("connections");
        field.setAccessible(true);
        ((Map<AbstractJingleConnection.Id, AbstractJingleConnection>) field.get(manager))
                .put(id, connection);
        return connection;
    }

    @Test
    public void resolvesRemotePeerRatherThanOwnAccount() throws Exception {
        final var call = liveCall("+15551234567@gateway.example/voice", "live");
        assertSame(
                call,
                manager.findJingleRtpConnection(account, Jid.of("+15551234567@gateway.example")));
        assertNull(manager.findJingleRtpConnection(account, account.getJid()));
        assertNull(
                manager.findJingleRtpConnection(
                        account, Jid.of("+15551234567@gateway.example/other")));
    }

    @Test
    public void cancelsLiveSessionAfterProposalHasBeenConsumed() throws Exception {
        final var call = liveCall("+15551234567@gateway.example", "migrated");
        // There is deliberately no pending proposal: proceed already consumed it.
        assertTrue(
                manager.endRtpSession(account, Jid.of("+15551234567@gateway.example"), "migrated"));
        verify(call).endCall();
    }

    @Test
    public void staleScreenCannotCancelNewSessionOrDifferentPeer() throws Exception {
        final var call = liveCall("+15551234567@gateway.example", "new");
        assertFalse(manager.endRtpSession(account, Jid.of("+15551234567@gateway.example"), "old"));
        assertFalse(manager.endRtpSession(account, Jid.of("+15550000000@gateway.example"), "new"));
        verify(call, never()).endCall();
    }
}
