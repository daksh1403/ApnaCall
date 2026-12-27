package dev.daksh.apnacall;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Map;

/**
 * Reads a photo of paper to the elder: a prescription, a bill, a school notice, a letter.
 * Document AI turns the photo into text, and Sarvam 105B explains that text in a few short
 * sentences in the elder's language, keeping names, medicines, doses, amounts and dates exactly.
 */
public final class Reader {

    /** Language names for the prompt, by the code {@link Phrases#code} gives. */
    static final Map<String, String> LANGUAGE = Map.ofEntries(
            Map.entry("hi", "Hindi"), Map.entry("bn", "Bengali"), Map.entry("gu", "Gujarati"),
            Map.entry("kn", "Kannada"), Map.entry("ml", "Malayalam"), Map.entry("mr", "Marathi"),
            Map.entry("od", "Odia"), Map.entry("pa", "Punjabi"), Map.entry("ta", "Tamil"),
            Map.entry("te", "Telugu"), Map.entry("en", "English"));

    /** Below this many letters a photo has no real writing in it (a selfie, a blurry shot). */
    static final int MIN_LETTERS = 4;

    /** Text sent to the model is cut here: a long document is summarised, not read word for word. */
    static final int MAX_CHARS = 6000;

    private final SarvamClient sarvam;

    public Reader(SarvamClient sarvam) {
        this.sarvam = sarvam;
    }

    /** What to say about the writing, or null when there is none. */
    public String explain(String markdown, String lang) throws IOException {
        String text = plain(markdown);
        if (!hasWriting(text)) return null;
        JSONObject reply = sarvam.chat(messages(text, lang), null, 500);
        String said = plain(reply.optString("content", ""));
        return said.isEmpty() ? null : said;
    }

    static String languageName(String lang) {
        return LANGUAGE.getOrDefault(Phrases.code(lang), "Hindi");
    }

    static JSONArray messages(String text, String lang) {
        String language = languageName(lang);
        String system = String.join("\n",
                "You are ApnaCall. An elderly Indian parent has photographed a paper and wants to hear what it says.",
                "Explain it in simple spoken " + language + ", in at most 5 short sentences.",
                "Start by saying what kind of paper it is, for example a prescription, a bill, a notice or a letter.",
                "Say only what is written. Keep names, medicine names, doses, amounts, phone numbers and dates exactly as written.",
                "Do not add advice, warnings or guesses of your own.",
                "Write plain sentences for speaking aloud: no lists, no headings, no markdown, no emoji.");
        String doc = text.length() > MAX_CHARS ? text.substring(0, MAX_CHARS) : text;
        try {
            return new JSONArray()
                    .put(new JSONObject().put("role", "system").put("content", system))
                    .put(new JSONObject().put("role", "user").put("content", "The paper says:\n" + doc));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Markdown and HTML marks removed, so the text reads and speaks cleanly. */
    static String plain(String s) {
        if (s == null) return "";
        return s.replaceAll("(?s)<!--.*?-->", " ")
                .replaceAll("<[^>]+>", " ")
                .replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", " ")        // images
                .replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1")      // links keep their text
                .replaceAll("(?m)^\\s{0,3}#{1,6}\\s*", "")           // headings
                .replaceAll("(?m)^\\s*[-*+]\\s+", "")                 // bullets
                .replaceAll("(?m)^\\s*\\|?\\s*:?-{3,}.*$", "")       // table rules
                .replaceAll("[*_`|]+", " ")
                .replaceAll("[ \\t]+", " ")
                .replaceAll("\\s*\\n\\s*", "\n")
                .trim();
    }

    static boolean hasWriting(String text) {
        int letters = 0;
        for (int i = 0; i < text.length() && letters < MIN_LETTERS; i++) {
            if (Character.isLetter(text.charAt(i))) letters++;
        }
        return letters >= MIN_LETTERS;
    }
}
