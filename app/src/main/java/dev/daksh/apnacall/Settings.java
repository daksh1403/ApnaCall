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

    public static void save(Context c, String apiKey, String family, String language) {
        prefs(c).edit()
                .putString("api_key", apiKey.trim())
                .putString("family", family.trim())
                .putString("language", language.trim().isEmpty() ? "hi-IN" : language.trim())
                .apply();
    }
}
