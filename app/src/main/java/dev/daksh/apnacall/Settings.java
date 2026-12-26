package dev.daksh.apnacall;

import android.content.Context;
import android.content.SharedPreferences;

/** Local settings, kept in the app's private storage on the phone only. */
public final class Settings {

    private static final String FILE = "apnacall";

    private Settings() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static String apiKey(Context c) {
        return prefs(c).getString("api_key", "");
    }

    public static String familyNames(Context c) {
        return prefs(c).getString("family", "");
    }

    /** The language the elder speaks and hears, e.g. hi-IN. */
    public static String language(Context c) {
        return prefs(c).getString("language", "hi-IN");
    }

    /** When ApnaCall last called this person, or first heard from them if it never has. 0 if neither. */
    public static long lastContact(Context c, String name) {
        String key = Family.normalize(name);
        SharedPreferences p = prefs(c);
        return p.getLong("call_" + key, p.getLong("seen_" + key, 0));
    }

    public static void markSeen(Context c, String name) {
        String key = "seen_" + Family.normalize(name);
        if (!prefs(c).contains(key)) prefs(c).edit().putLong(key, System.currentTimeMillis()).apply();
    }

    public static void markCalled(Context c, String name) {
        prefs(c).edit().putLong("call_" + Family.normalize(name), System.currentTimeMillis()).apply();
    }

    public static long lastNudge(Context c, String name) {
        return prefs(c).getLong("nudge_" + Family.normalize(name), 0);
    }

    public static void markNudged(Context c, String name) {
        prefs(c).edit().putLong("nudge_" + Family.normalize(name), System.currentTimeMillis()).apply();
    }

    public static void save(Context c, String apiKey, String family, String language) {
        prefs(c).edit()
                .putString("api_key", apiKey.trim())
                .putString("family", family.trim())
                .putString("language", language.trim().isEmpty() ? "hi-IN" : language.trim())
                .apply();
    }
}
