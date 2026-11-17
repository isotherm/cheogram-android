package eu.siacs.conversations.entities;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.os.Build;

import eu.siacs.conversations.Conversations;
import eu.siacs.conversations.utils.UIHelper;
import eu.siacs.conversations.xmpp.Jid;

import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = Build.VERSION_CODES.TIRAMISU, application = Conversations.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class MessageTest {

    @Test
    public void extractLinksIgnoresInvalidUris() {
        final var conversation = mock(Conversational.class);
        when(conversation.getUuid()).thenReturn("test-uuid");
        when(conversation.getAddress()).thenReturn(Jid.ofLocalAndDomain("test", "example.com"));

        final var message = new Message(conversation, "https://example.com?q=%s", Message.ENCRYPTION_NONE);
        Assert.assertEquals(0, message.getLinks().size());
    }

    @Test
    public void displayNameUsesIndividualContactInSingleConversation() {
        final var conversation = mock(Conversational.class);
        when(conversation.getUuid()).thenReturn("test-uuid");
        when(conversation.getAddress()).thenReturn(Jid.ofLocalAndDomain("group", "example.com"));
        when(conversation.getMode()).thenReturn(Conversational.MODE_SINGLE);

        final var groupContact = mock(Contact.class);
        when(groupContact.getDisplayName()).thenReturn("Chat with Dave, Jim, and Karen");
        when(conversation.getContact()).thenReturn(groupContact);

        final var daveJid = Jid.ofLocalAndDomain("dave", "example.com");
        final var dave = mock(Contact.class);
        when(dave.getDisplayName()).thenReturn("Dave");
        final var roster = mock(Roster.class);
        when(roster.getContact(daveJid)).thenReturn(dave);
        final var account = mock(Account.class);
        when(account.getRoster()).thenReturn(roster);
        when(conversation.getAccount()).thenReturn(account);

        final var message = new Message(conversation, "hi", Message.ENCRYPTION_NONE);
        message.setStatus(Message.STATUS_RECEIVED);
        message.setTrueCounterpart(daveJid);

        Assert.assertEquals("Dave", UIHelper.getMessageDisplayName(message));
    }
}
