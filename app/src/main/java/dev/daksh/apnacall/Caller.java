package dev.daksh.apnacall;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.Data;

/**
 * Starts a call to a family member. It prefers a WhatsApp voice call, because that is free and is
 * how most families already call. If the contact has no WhatsApp, it falls back to a normal phone call
 * in the dialler. The contact is found by the same name the family list uses.
 */
public final class Caller {

    /** WhatsApp and WhatsApp Business each add a "voice call" row to the contacts they know. */
    static final String[][] WHATSAPP_CALL = {
            {"com.whatsapp", "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"},
            {"com.whatsapp.w4b", "vnd.android.cursor.item/vnd.com.whatsapp.w4b.voip.call"},
    };

    public enum How { WHATSAPP, PHONE }

    /** A call ready to start: the intent, and whether it is a WhatsApp or phone call. */
    public record Call(Intent intent, How how) {}

    private Caller() {}

    /** The call for this name, or null if the contact is not in the phone. */
    public static Call find(Context c, String name) {
        ContentResolver cr = c.getContentResolver();
        String key = Family.normalize(name);
        for (String[] app : WHATSAPP_CALL) {
            try (Cursor row = cr.query(Data.CONTENT_URI,
                    new String[]{Data._ID, Data.DISPLAY_NAME},
                    Data.MIMETYPE + " = ?", new String[]{app[1]}, null)) {
                while (row != null && row.moveToNext()) {
                    if (!key.equals(Family.normalize(row.getString(1)))) continue;
                    Intent call = new Intent(Intent.ACTION_VIEW)
                            .setDataAndType(Uri.withAppendedPath(Data.CONTENT_URI, row.getString(0)), app[1])
                            .setPackage(app[0])
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    if (call.resolveActivity(c.getPackageManager()) != null) return new Call(call, How.WHATSAPP);
                }
            }
        }
        try (Cursor row = cr.query(Phone.CONTENT_URI,
                new String[]{Phone.DISPLAY_NAME, Phone.NUMBER}, null, null, null)) {
            while (row != null && row.moveToNext()) {
                if (key.equals(Family.normalize(row.getString(0)))) {
                    Intent dial = new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", row.getString(1), null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    return new Call(dial, How.PHONE);
                }
            }
        }
        return null;
    }

    /** The contact's phone number as saved, or null if the contact is not in the phone. */
    static String number(Context c, String name) {
        String key = Family.normalize(name);
        try (Cursor row = c.getContentResolver().query(Phone.CONTENT_URI,
                new String[]{Phone.DISPLAY_NAME, Phone.NUMBER}, null, null, null)) {
            while (row != null && row.moveToNext()) {
                if (key.equals(Family.normalize(row.getString(0)))) return row.getString(1);
            }
        }
        return null;
    }

    /**
     * A saved number in the form WhatsApp uses for a chat: country code and digits only.
     * "+91 98765 43210", "098765 43210" and "9876543210" all become "919876543210".
     */
    static String whatsappId(String saved) {
        if (saved == null) return null;
        String digits = saved.replaceAll("\\D", "");
        if (saved.trim().startsWith("+")) return digits.length() >= 8 ? digits : null;
        if (digits.startsWith("00")) digits = digits.substring(2);
        else if (digits.length() == 11 && digits.startsWith("0")) digits = "91" + digits.substring(1);
        else if (digits.length() == 10) digits = "91" + digits;
        return digits.length() >= 11 ? digits : null;
    }

    /** The family name the elder meant: the model's choice if it is on the list, else the latest sender. */
    static String resolve(String chosen, String latestSender, Family family) {
        if (chosen != null && family.contains(chosen)) return family.canonical(chosen);
        if (latestSender != null && family.contains(latestSender)) return family.canonical(latestSender);
        return null;
    }
}
