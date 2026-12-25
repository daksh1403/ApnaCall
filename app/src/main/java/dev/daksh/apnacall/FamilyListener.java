package dev.daksh.apnacall;

import android.app.Notification;
import android.app.Person;
import android.app.RemoteInput;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Reads WhatsApp notifications and passes on messages from the family allowlist only.
 * Group chats and everyone outside the allowlist are ignored and never stored.
 */
public class FamilyListener extends NotificationListenerService {

    static final String WHATSAPP = "com.whatsapp";
    static final String WHATSAPP_BUSINESS = "com.whatsapp.w4b";

    private String lastSeen = "";

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        String pkg = sbn.getPackageName();
        if (!WHATSAPP.equals(pkg) && !WHATSAPP_BUSINESS.equals(pkg)) return;
        Notification n = sbn.getNotification();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        Bundle extras = n.extras;
        if (extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)) return;

        String sender, text;
        long time = sbn.getPostTime();
        Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable.class);
        if (messages != null && messages.length > 0) {
            // In a WhatsApp conversation notification the newest line is last. Lines the user sent
            // (for example a reply ApnaCall just sent) have no sender: never treat those as family.
            if (!(messages[messages.length - 1] instanceof Bundle last)) return;
            Person person = last.getParcelable("sender_person", Person.class);
            sender = person != null ? str(person.getName()) : str(last.getCharSequence("sender"));
            text = str(last.getCharSequence("text"));
            time = last.getLong("time", time);
            if (!isFromFamilySide(sender, text)) return;
        } else {
            sender = str(extras.getCharSequence(Notification.EXTRA_TITLE));
            text = str(extras.getCharSequence(Notification.EXTRA_TEXT));
            if (!isFromFamilySide(sender, text)) return;
        }

        Family family = new Family(Settings.familyNames(this));
        if (!family.contains(sender)) return;

        String seen = sbn.getKey() + "|" + time + "|" + text;
        if (seen.equals(lastSeen)) return;
        lastSeen = seen;

        Notification.Action reply = null;
        RemoteInput input = null;
        if (n.actions != null) {
            for (Notification.Action a : n.actions) {
                RemoteInput[] inputs = a.getRemoteInputs();
                if (inputs != null && inputs.length > 0 && inputs[0].getAllowFreeFormInput()) {
                    reply = a;
                    input = inputs[0];
                    break;
                }
            }
        }
        MessageStore.post(new FamilyMessage(sender, text, pkg, sbn.getPostTime(), reply, input));
    }

    private static String str(CharSequence cs) {
        return cs == null ? null : cs.toString().trim();
    }

    /** A line is someone else's message only if it has both a sender and some text. */
    static boolean isFromFamilySide(String sender, String text) {
        return sender != null && !sender.isEmpty() && text != null && !text.isEmpty();
    }
}
