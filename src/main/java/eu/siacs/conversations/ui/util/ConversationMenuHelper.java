package eu.siacs.conversations.ui.util;

import android.content.Intent;
import android.view.MenuItem;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.common.base.Optional;

import eu.siacs.conversations.R;
import eu.siacs.conversations.entities.Conversation;
import eu.siacs.conversations.services.XmppConnectionService;
import eu.siacs.conversations.ui.ConferenceDetailsActivity;
import eu.siacs.conversations.ui.RtpSessionActivity;
import eu.siacs.conversations.ui.XmppActivity;
import eu.siacs.conversations.utils.TimeFrameUtils;
import eu.siacs.conversations.xmpp.jingle.AbstractJingleConnection;
import eu.siacs.conversations.xmpp.jingle.JingleConnectionManager;
import eu.siacs.conversations.xmpp.jingle.Media;
import eu.siacs.conversations.xmpp.jingle.OngoingRtpSession;

public final class ConversationMenuHelper {

    private ConversationMenuHelper() {}

    public static boolean onOptionsItemSelected(
            final XmppActivity activity, final Conversation conversation, final MenuItem item) {
        final XmppConnectionService service = activity.xmppConnectionService;
        if (service == null || conversation == null) {
            return false;
        }
        switch (item.getItemId()) {
            case R.id.action_toggle_pinned:
                togglePinned(activity, conversation);
                return true;
            case R.id.action_mute:
                showMuteDialog(activity, conversation);
                return true;
            case R.id.action_unmute:
                unmute(activity, conversation);
                return true;
            case R.id.action_archive:
                service.archiveConversation(conversation);
                return true;
            case R.id.action_muc_details:
                ConferenceDetailsActivity.open(activity, conversation);
                return true;
            case R.id.action_contact_details:
                activity.switchToContactDetails(conversation.getContact());
                return true;
            case R.id.action_block_avatar:
                showBlockAvatarDialog(activity, conversation);
                return true;
            case R.id.action_ongoing_call:
                returnToOngoingCall(activity, conversation);
                return true;
            default:
                return false;
        }
    }

    public static void togglePinned(final XmppActivity activity, final Conversation conversation) {
        final boolean pinned =
                conversation.getBooleanAttribute(Conversation.ATTRIBUTE_PINNED_ON_TOP, false);
        conversation.setAttribute(Conversation.ATTRIBUTE_PINNED_ON_TOP, !pinned);
        persist(activity, conversation);
    }

    public static void showMuteDialog(final XmppActivity activity, final Conversation conversation) {
        final int[] durations =
                activity.getResources().getIntArray(R.array.mute_options_durations);
        final CharSequence[] labels = new CharSequence[durations.length];
        for (int i = 0; i < durations.length; ++i) {
            if (durations[i] == -1) {
                labels[i] = activity.getString(R.string.until_further_notice);
            } else {
                labels[i] = TimeFrameUtils.resolve(activity, 1000L * durations[i]);
            }
        }
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.disable_notifications)
                .setItems(
                        labels,
                        (dialog, which) -> {
                            final long till =
                                    durations[which] == -1
                                            ? Long.MAX_VALUE
                                            : System.currentTimeMillis()
                                                    + (durations[which] * 1000L);
                            conversation.setMutedTill(till);
                            persist(activity, conversation);
                        })
                .create()
                .show();
    }

    public static void unmute(final XmppActivity activity, final Conversation conversation) {
        conversation.setMutedTill(0);
        persist(activity, conversation);
    }

    private static void persist(final XmppActivity activity, final Conversation conversation) {
        activity.xmppConnectionService.updateConversation(conversation);
        activity.xmppConnectionService.updateConversationUi();
        activity.invalidateOptionsMenu();
    }

    public static void showBlockAvatarDialog(
            final XmppActivity activity, final Conversation conversation) {
        final XmppConnectionService service = activity.xmppConnectionService;
        final var avatarFile =
                service.getFileBackend().getAvatarFile(conversation.getContact().getAvatar());
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.block_media)
                .setMessage("Do you really want to block this avatar?")
                .setPositiveButton(
                        R.string.yes,
                        (dialog, whichButton) -> {
                            service.blockMedia(avatarFile);
                            avatarFile.delete();
                            activity.avatarService().clear(conversation);
                            conversation.getContact().setAvatar(null);
                            service.updateConversationUi();
                        })
                .setNegativeButton(R.string.no, null)
                .show();
    }

    public static void returnToOngoingCall(
            final XmppActivity activity, final Conversation conversation) {
        final Optional<OngoingRtpSession> ongoingRtpSession =
                activity
                        .xmppConnectionService
                        .getJingleConnectionManager()
                        .getOngoingRtpConnection(conversation.getContact());
        if (!ongoingRtpSession.isPresent()) {
            return;
        }
        final OngoingRtpSession id = ongoingRtpSession.get();
        final Intent intent = new Intent(activity, RtpSessionActivity.class);
        intent.setAction(Intent.ACTION_VIEW);
        intent.putExtra(
                RtpSessionActivity.EXTRA_ACCOUNT, id.getAccount().getJid().asBareJid().toString());
        intent.putExtra(RtpSessionActivity.EXTRA_WITH, id.getWith().toString());
        if (id instanceof AbstractJingleConnection) {
            intent.putExtra(RtpSessionActivity.EXTRA_SESSION_ID, id.getSessionId());
        } else if (id instanceof JingleConnectionManager.RtpSessionProposal proposal) {
            intent.putExtra(
                    RtpSessionActivity.EXTRA_LAST_ACTION,
                    Media.audioOnly(proposal.media)
                            ? RtpSessionActivity.ACTION_MAKE_VOICE_CALL
                            : RtpSessionActivity.ACTION_MAKE_VIDEO_CALL);
            intent.putExtra(RtpSessionActivity.EXTRA_PROPOSED_SESSION_ID, proposal.sessionId);
        }
        activity.startActivity(intent);
    }
}
