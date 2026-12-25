package dev.daksh.apnacall;

import android.app.Notification;
import android.app.RemoteInput;

/** One incoming WhatsApp message from a family member, with WhatsApp's own reply action. */
public final class FamilyMessage {
    public final String sender;
    public final String text;
    public final String packageName;
    public final long postedAt;
    /** WhatsApp's inline "Reply" action, used on Day 2 to send a confirmed reply. May be null. */
    public final Notification.Action replyAction;
    public final RemoteInput replyInput;

    public FamilyMessage(String sender, String text, String packageName, long postedAt,
                         Notification.Action replyAction, RemoteInput replyInput) {
        this.sender = sender;
        this.text = text;
        this.packageName = packageName;
        this.postedAt = postedAt;
        this.replyAction = replyAction;
        this.replyInput = replyInput;
    }

    public boolean canReply() {
        return replyAction != null && replyInput != null;
    }
}
