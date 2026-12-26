package dev.daksh.apnacall;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The family allowlist. ApnaCall only reads and replies to these contacts, never anyone else.
 * Names are compared loosely: case, spacing and emoji are ignored, so "Mom 👩" matches "mom".
 */
public final class Family {

    private final List<String> names = new ArrayList<>();
    private final List<String> shown = new ArrayList<>();

    public Family(String commaSeparated) {
        if (commaSeparated == null) return;
        for (String part : commaSeparated.split(",")) {
            String key = normalize(part);
            if (!key.isEmpty() && !names.contains(key)) {
                names.add(key);
                shown.add(part.trim());
            }
        }
    }

    public boolean isEmpty() {
        return names.isEmpty();
    }

    /** True if the notification's sender is one of the family names. */
    public boolean contains(String sender) {
        String key = normalize(sender);
        return !key.isEmpty() && names.contains(key);
    }

    /** The names as the family typed them, in order, e.g. ["Mom", "Rahul"]. */
    public List<String> names() {
        return java.util.Collections.unmodifiableList(shown);
    }

    /** The family's own spelling of a name that {@link #contains} matched, e.g. "mom 👩" -> "Mom". */
    public String canonical(String sender) {
        int i = names.indexOf(normalize(sender));
        return i < 0 ? null : shown.get(i);
    }

    /** Keeps letters and digits from any script (Hindi included), lower-cased, single-spaced. */
    static String normalize(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFC);
        StringBuilder out = new StringBuilder();
        boolean space = false;
        for (int i = 0; i < n.length(); ) {
            int cp = n.codePointAt(i);
            i += Character.charCount(cp);
            int type = Character.getType(cp);
            boolean keep = Character.isLetterOrDigit(cp)
                    || type == Character.NON_SPACING_MARK
                    || type == Character.COMBINING_SPACING_MARK;
            if (keep) {
                if (space && out.length() > 0) out.append(' ');
                out.appendCodePoint(Character.toLowerCase(cp));
                space = false;
            } else if (Character.isWhitespace(cp)) {
                space = true;
            }
        }
        return out.toString().toLowerCase(Locale.ROOT);
    }
}
