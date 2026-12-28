package dev.daksh.apnacall;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What was read from a photographed paper, and the English sentences ApnaCall says about it.
 *
 * Sarvam 105B only fills in the facts (as JSON). The sentences are built here, in code, so the
 * elder never hears a dose, a time or a number of days that is not on the paper. A medicine name
 * that looks misread, or instructions that cannot be read, are never guessed: ApnaCall says that
 * part is hard to read and asks them to check with the doctor or the chemist.
 */
public final class Paper {

    public static final class Medicine {
        final String name, instructions;
        /** False when the name looks misread. Reader also asks the model about each name on its own. */
        boolean real;

        /** The name without "Tab" in front or instructions ("i OD x 10/7") after it. */
        String spoken() {
            String bare = INSTRUCTIONS.matcher(FORM.matcher(name).replaceFirst("")).replaceFirst("").trim();
            return bare.isEmpty() ? name : bare;
        }

        Medicine(String name, boolean real, String instructions) {
            this.name = name;
            this.real = real;
            this.instructions = instructions;
        }
    }

    final String kind, from, date;
    final List<Medicine> medicines;
    final List<String> summary;

    Paper(String kind, String from, String date, List<Medicine> medicines, List<String> summary) {
        this.kind = kind;
        this.from = from;
        this.date = date;
        this.medicines = medicines;
        this.summary = summary;
    }

    /** The paper as the model described it, or null if the reply was not the JSON asked for. */
    static Paper parse(String reply) {
        return parse(reply, null);
    }

    /**
     * Like {@link #parse(String)}, but checked against the text read from the photo: a sender, date
     * or medicine name that is not written there word for word is treated as unread, and a summary
     * sentence with a number that is not on the paper is dropped.
     */
    static Paper parse(String reply, String source) {
        if (reply == null) return null;
        int start = reply.indexOf('{'), end = reply.lastIndexOf('}');
        if (start < 0 || end <= start) return null;
        try {
            JSONObject o = new JSONObject(reply.substring(start, end + 1));
            List<Medicine> medicines = new ArrayList<>();
            JSONArray ms = o.optJSONArray("medicines");
            for (int i = 0; ms != null && i < ms.length(); i++) {
                JSONObject m = ms.optJSONObject(i);
                if (m == null || text(m, "as_written").isEmpty()) continue;
                String name = text(m, "as_written");
                boolean real = m.optBoolean("is_real_medicine", false) && written(name, source);
                // The model often puts the dose, how often and how long in the wrong fields, or drops
                // part of them, so all of it is read together with the medicine's own line on the paper.
                String instructions = String.join(" ", name, text(m, "dose"), text(m, "how_often"), text(m, "how_long"),
                        lineWith(name, source)).trim();
                medicines.add(new Medicine(name, real, instructions));
            }
            List<String> summary = new ArrayList<>();
            JSONArray ss = o.optJSONArray("summary");
            for (int i = 0; ss != null && i < ss.length() && summary.size() < 3; i++) {
                String s = ss.optString(i, "").trim();
                if (!s.isEmpty() && numbersWritten(s, source)) summary.add(s);
            }
            String from = text(o, "from"), date = text(o, "date");
            return new Paper(text(o, "kind").toLowerCase(Locale.ROOT), written(from, source) ? from : "",
                    written(date, source) && looksLikeDate(date) ? date : "", medicines, summary);
        } catch (org.json.JSONException e) {
            return null;
        }
    }

    private static String squash(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    /** True if the words appear on the paper as written (no source means nothing to check). */
    static boolean written(String words, String source) {
        return source == null || words.isEmpty() || squash(source).contains(squash(words));
    }

    /** The line of the paper that has this name on it, or "" if none does. */
    static String lineWith(String name, String source) {
        if (source == null || name.isEmpty()) return "";
        for (String line : source.split("\n")) if (squash(line).contains(squash(name))) return line;
        return "";
    }

    private static final Pattern MONTH = Pattern.compile(
            "(?i)\\b(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\b");

    /** "30/1/19" or "12 Jan 2027" is a date; "27 M A", half read, is not. */
    static boolean looksLikeDate(String s) {
        Matcher n = NUMBER.matcher(s);
        int numbers = 0;
        while (n.find()) numbers++;
        return numbers >= 2 && (numbers >= 3 || MONTH.matcher(s).find());
    }

    private static final Pattern NUMBER = Pattern.compile("\\d+");

    private static boolean numbersWritten(String sentence, String source) {
        if (source == null) return true;
        Matcher n = NUMBER.matcher(sentence);
        while (n.find()) if (!source.contains(n.group())) return false;
        return true;
    }

    private static final Pattern INSTRUCTIONS = Pattern.compile(
            "(?i)\\s+(\\b(i{1,3}|qty|x|od|qd|bd|bid|tds|tid|qid|qds|hs|sos|prn)\\b|\\d+\\s*/\\s*\\d+|[01]\\s*-\\s*[01]\\s*-\\s*[01]).*$");
    private static final Pattern FORM = Pattern.compile("(?i)^(tabs?|tablets?|caps?|capsules?|syp|syrup|inj)\\.?\\s+");
    private static final Pattern STRENGTH = Pattern.compile("(?i)\\b\\d+(\\.\\d+)?\\s*(mg|mcg|g|ml|iu)\\b");

    private static String text(JSONObject o, String key) {
        Object v = o.opt(key);
        return v instanceof String ? ((String) v).trim() : "";
    }

    private static final String[] ORDINAL = {"first", "second", "third", "fourth", "fifth"};

    /** What ApnaCall says, in English, before it is translated into the elder's language. */
    String speech() {
        List<String> said = new ArrayList<>();
        boolean prescription = kind.equals("prescription") || !medicines.isEmpty();
        String what = prescription ? "a prescription" : switch (kind) {
            case "bill" -> "a bill";
            case "notice" -> "a notice";
            case "letter" -> "a letter";
            default -> "a paper";
        };
        StringBuilder first = new StringBuilder("This is ").append(what);
        if (!from.isEmpty()) first.append(" from ").append(from);
        if (!date.isEmpty()) first.append(", dated ").append(date);
        said.add(first.append('.').toString());

        boolean unclear = false;
        if (prescription) {
            if (medicines.isEmpty()) {
                said.add("I could not read the medicine names.");
                unclear = true;
            }
            // Misread names are not counted: the model may split one unreadable line into several.
            int n = 0;
            for (Medicine m : medicines) {
                if (!m.real) continue;
                String which = n < ORDINAL.length ? "The " + ORDINAL[n] + " medicine" : "The next medicine";
                n++;
                String all = m.instructions;
                String name = m.spoken();
                Matcher strength = STRENGTH.matcher(all);
                String dose = strength.find() && !squash(name).contains(squash(strength.group())) ? ", " + strength.group() : "";
                StringBuilder s = new StringBuilder(which).append(" is ").append(name).append(dose).append('.');
                String often = howOften(all), days = howLong(all);
                if (often != null && days != null) s.append(" Take it ").append(often).append(", for ").append(days).append('.');
                else if (often != null) s.append(" Take it ").append(often).append('.');
                else if (days != null) s.append(" Take it for ").append(days).append('.');
                else if (hasOtherWriting(all, name)) {
                    s.append(" How to take it is hard to read.");
                    unclear = true;
                }
                said.add(s.toString());
            }
        } else {
            said.addAll(summary);
        }
        if (misreadNames()) {
            said.add(medicines.stream().anyMatch(m -> m.real)
                    ? "Some other medicine names are hard to read." : "The medicine names are hard to read.");
            unclear = true;
        }
        if (unclear) said.add("Please check it with the doctor or the chemist.");
        return String.join(" ", said);
    }

    /** True if there is writing beside the name and the dose, which must be how to take it. */
    private static boolean hasOtherWriting(String all, String name) {
        String rest = STRENGTH.matcher(squash(all).replace(squash(name), " ")).replaceAll(" ");
        rest = rest.replaceAll("(?i)\\b(tabs?|tablets?|caps?|capsules?|syp|syrup|inj)\\b", " ");
        return rest.chars().anyMatch(Character::isLetterOrDigit);
    }

    private boolean misreadNames() {
        return medicines.stream().anyMatch(m -> !m.real);
    }

    private static boolean hasDigit(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.isDigit(s.charAt(i))) return true;
        return false;
    }

    private static final Pattern WORD = Pattern.compile("[A-Za-z]+");
    private static final Pattern DOTS = Pattern.compile("\\b([01])\\s*-\\s*([01])\\s*-\\s*([01])\\b");
    private static final Pattern PLAIN = Pattern.compile(
            "(?i)\\b(daily|day|days|morning|afternoon|evening|night|bedtime|week|hour|hours|meal|meals|food|breakfast|lunch|dinner|once|twice|times)\\b");

    /** How often, in plain words: OD is once a day, 1-0-1 is morning and night. Null if it cannot be read. */
    static String howOften(String written) {
        if (written == null || written.isBlank()) return null;
        Matcher w = WORD.matcher(written);
        while (w.find()) {
            switch (w.group().toUpperCase(Locale.ROOT)) {
                case "OD", "QD": return "once a day";
                case "BD", "BID": return "twice a day";
                case "TDS", "TID": return "three times a day";
                case "QID", "QDS": return "four times a day";
                case "HS": return "at bedtime";
                case "SOS", "PRN": return "only when needed";
                default: break;
            }
        }
        Matcher d = DOTS.matcher(written);
        if (d.find()) {
            List<String> times = new ArrayList<>();
            if (d.group(1).equals("1")) times.add("morning");
            if (d.group(2).equals("1")) times.add("afternoon");
            if (d.group(3).equals("1")) times.add("night");
            if (times.isEmpty()) return null;
            String last = times.remove(times.size() - 1);
            return "in the " + (times.isEmpty() ? last : String.join(", ", times) + " and " + last);
        }
        return PLAIN.matcher(written).find() ? written.trim() : null;
    }

    private static final Pattern SLASH = Pattern.compile("(\\d+)\\s*/\\s*(7|12|52)\\b");
    private static final Pattern SPELLED = Pattern.compile("(?i)(\\d+)\\s*(days?|weeks?|months?)\\b");

    /** How long, in plain words: 10/7 is 10 days, 3/12 is 3 months. Null if it cannot be read. */
    static String howLong(String written) {
        if (written == null || written.isBlank()) return null;
        Matcher s = SLASH.matcher(written);
        if (s.find()) {
            int n = Integer.parseInt(s.group(1));
            String unit = switch (s.group(2)) {
                case "7" -> "day";
                case "12" -> "month";
                default -> "week";
            };
            return n + " " + unit + (n == 1 ? "" : "s");
        }
        Matcher p = SPELLED.matcher(written);
        return p.find() ? p.group(1) + " " + p.group(2).toLowerCase(Locale.ROOT) : null;
    }
}
