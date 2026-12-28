package dev.daksh.apnacall;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Map;

/**
 * Reads a photo of paper to the elder: a prescription, a bill, a school notice, a letter.
 * Document AI turns the photo into text. Sarvam 105B only pulls the facts out of that text as
 * JSON, and checks that each medicine name is a real medicine. {@link Paper} then builds the
 * sentences in code, so nothing is said that is not on the paper, and Sarvam Translate turns
 * them into the elder's language.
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
        JSONObject reply = sarvam.chat(messages(text), null, 800);
        Paper paper = Paper.parse(reply.optString("content", ""), text);
        if (paper != null) {
            for (Paper.Medicine m : paper.medicines) {
                if (m.real) m.real = isMedicine(m.spoken());
            }
        }
        String english = paper == null ? UNREADABLE : paper.speech();
        return Phrases.code(lang).equals("en") ? english : sarvam.translate(english, lang);
    }

    /**
     * Asked one name at a time, Sarvam 105B is far better at telling a real medicine from misread
     * handwriting than inside the long JSON answer. Anything but a clear yes counts as misread.
     */
    boolean isMedicine(String name) throws IOException {
        JSONObject reply = sarvam.chat(checkMessages(name), null, 5);
        return reply.optString("content", "").trim().toLowerCase(java.util.Locale.ROOT).startsWith("yes");
    }

    static JSONArray checkMessages(String name) {
        try {
            return new JSONArray()
                    .put(new JSONObject().put("role", "system").put("content",
                            "You check medicine names read by OCR from handwritten prescriptions. Answer with one word: "
                            + "yes if the text is the name of a real medicine or medicine brand sold somewhere in the world "
                            + "(small spelling slips are fine), no if it is not a real medicine, a misread word, or you are not sure."))
                    .put(new JSONObject().put("role", "user").put("content", "Text: " + name));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static final String UNREADABLE = "I could not read this paper clearly. Please take the photo again in good light.";

    static String languageName(String lang) {
        return LANGUAGE.getOrDefault(Phrases.code(lang), "Hindi");
    }

    static JSONArray messages(String text) {
        String system = String.join("\n",
                "You read text that was taken from a photo of a paper. Handwriting in it is often misread.",
                "Return only JSON, no other text, in this shape:",
                "{\"kind\": \"prescription|bill|notice|letter|other\", \"from\": \"the clinic, shop, school or sender, or empty\", \"date\": \"as written, or empty\",",
                " \"medicines\": [{\"as_written\": \"the medicine name exactly as in the text\", \"is_real_medicine\": true, \"dose\": \"as written, or empty\", \"how_often\": \"as written, or empty\", \"how_long\": \"as written, or empty\"}],",
                " \"summary\": [\"for a paper that is not a prescription: up to 3 short plain English sentences with only what is written, such as amounts, due dates and names\"]}",
                "is_real_medicine is true only if as_written is the name of a real medicine, or a close spelling of one. Misread handwriting that is not a medicine name is false.",
                "Copy dose, how_often and how_long only from the text. Leave a field empty when it is not written. Never fill a field from what is usual.",
                "Leave out patient ID numbers, serial numbers, signatures and printed form labels. Do not add advice or guesses of your own.");
        String doc = text.length() > MAX_CHARS ? text.substring(0, MAX_CHARS) : text;
        try {
            return new JSONArray()
                    .put(new JSONObject().put("role", "system").put("content", system))
                    .put(new JSONObject().put("role", "user").put("content", "Text from the photo:\n" + doc));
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
