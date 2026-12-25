package dev.daksh.apnacall;

import java.lang.Character.UnicodeScript;

/** Checks whether a message is already written in the elder's language, so we skip translation. */
public final class Script {

    private Script() {}

    static UnicodeScript forLanguage(String lang) {
        String code = lang == null ? "" : lang.split("-")[0];
        return switch (code) {
            case "hi", "mr" -> UnicodeScript.DEVANAGARI;
            case "bn" -> UnicodeScript.BENGALI;
            case "ta" -> UnicodeScript.TAMIL;
            case "te" -> UnicodeScript.TELUGU;
            case "kn" -> UnicodeScript.KANNADA;
            case "ml" -> UnicodeScript.MALAYALAM;
            case "gu" -> UnicodeScript.GUJARATI;
            case "pa" -> UnicodeScript.GURMUKHI;
            case "od" -> UnicodeScript.ORIYA;
            default -> UnicodeScript.LATIN;
        };
    }

    /** True if most letters in the text belong to the language's script. */
    public static boolean matches(String text, String lang) {
        UnicodeScript want = forLanguage(lang);
        int letters = 0, hits = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (!Character.isLetter(cp)) continue;
            letters++;
            if (UnicodeScript.of(cp) == want) hits++;
        }
        return letters == 0 || hits * 2 > letters;
    }
}
