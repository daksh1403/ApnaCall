package dev.daksh.apnacall;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

/**
 * Sends the photo of a paper to a family member on WhatsApp, so a son or daughter can see the
 * prescription or bill their parent just heard. ApnaCall only opens the chat with the photo and
 * what was read out; the parent still taps WhatsApp's own send button, so nothing goes on its own.
 */
public final class Share {

    private Share() {}

    /** Who the paper goes to: the latest family sender, else the first name on the family list. */
    static String to(Family family, FamilyMessage latest) {
        if (latest != null && family.contains(latest.sender)) return family.canonical(latest.sender);
        return family.names().isEmpty() ? null : family.names().get(0);
    }

    /** The WhatsApp share for the saved paper photo, or null if WhatsApp is not installed. */
    static Intent paper(Context c, String name, String said) {
        String app = installed(c, "com.whatsapp") ? "com.whatsapp"
                : installed(c, "com.whatsapp.w4b") ? "com.whatsapp.w4b" : null;
        if (app == null) return null;
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("image/jpeg")
                .putExtra(Intent.EXTRA_STREAM, PhotoProvider.PHOTO)
                .putExtra(Intent.EXTRA_TEXT, said)
                .setPackage(app)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        // With the number, WhatsApp opens that person's chat directly; without it, it asks which chat.
        try {
            String id = Caller.whatsappId(Caller.number(c, name));
            if (id != null) send.putExtra("jid", id + "@s.whatsapp.net");
        } catch (SecurityException noContactsAccess) {
            // WhatsApp will ask which chat instead.
        }
        return send;
    }

    private static boolean installed(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}
