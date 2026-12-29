package dev.daksh.apnacall;

import dev.daksh.apnacall.PhraseTable.Key;

/**
 * Everything ApnaCall says or shows. Hindi and English are written by hand; Bengali, Gujarati,
 * Kannada, Malayalam, Marathi, Odia, Punjabi, Tamil and Telugu come from {@link PhraseTable},
 * generated with Sarvam Translate. Names and replies are never inside a translated phrase.
 */
public final class Phrases {

    private Phrases() {}

    /** The Indian languages ApnaCall can speak, listen and show its screen in. */
    public static final String[] LANGUAGES = {
            "hi-IN", "bn-IN", "gu-IN", "kn-IN", "ml-IN", "mr-IN", "od-IN", "pa-IN", "ta-IN", "te-IN", "en-IN"};

    /** Names for {@link #LANGUAGES}, in the same order, written in each language's own script. */
    public static final String[] LANGUAGE_NAMES = {
            "हिन्दी (Hindi)", "বাংলা (Bengali)", "ગુજરાતી (Gujarati)", "ಕನ್ನಡ (Kannada)", "മലയാളം (Malayalam)",
            "मराठी (Marathi)", "ଓଡ଼ିଆ (Odia)", "ਪੰਜਾਬੀ (Punjabi)", "தமிழ் (Tamil)", "తెలుగు (Telugu)", "English"};

    static String code(String lang) {
        return lang == null ? "en" : lang.split("-")[0];
    }

    private static boolean hindi(String lang) {
        return code(lang).equals("hi");
    }

    /** The phrase in a generated language, or null for Hindi, English and unknown codes. */
    static String table(String lang, Key key) {
        String[] row = PhraseTable.BY_LANGUAGE.get(code(lang));
        return row == null ? null : row[key.ordinal()];
    }

    private static String pick(String lang, Key key, String hi, String en) {
        if (hindi(lang)) return hi;
        String t = table(lang, key);
        return t != null ? t : en;
    }

    public static String talk(String l) { return pick(l, Key.TALK, "बोलिए", "Talk"); }
    public static String stop(String l) { return pick(l, Key.STOP, "बस, हो गया", "Done"); }
    public static String sendButton(String l) { return pick(l, Key.SEND_BUTTON, "हाँ, भेजो", "Yes, send"); }
    public static String cancelButton(String l) { return pick(l, Key.CANCEL_BUTTON, "नहीं, रहने दो", "No, cancel"); }
    public static String tapToTalk(String l) { return pick(l, Key.TAP_TO_TALK, "बोलने के लिए बड़ा बटन दबाइए।", "Tap the big button to talk."); }
    public static String listening(String l) { return pick(l, Key.LISTENING, "सुन रही हूँ… बोलकर फिर बटन दबाइए।", "Listening… tap again when you finish."); }
    public static String thinking(String l) { return pick(l, Key.THINKING, "एक पल…", "One moment…"); }
    public static String speaking(String l) { return pick(l, Key.SPEAKING, "सुनाया जा रहा है…", "Reading it out…"); }
    public static String didNotHear(String l) { return pick(l, Key.DID_NOT_HEAR, "माफ़ कीजिए, मैं सुन नहीं पाई। फिर से बोलिए।", "Sorry, I didn't catch that. Please say it again."); }
    public static String noMessage(String l) { return pick(l, Key.NO_MESSAGE, "अभी परिवार से कोई नया संदेश नहीं है।", "No new family message yet."); }
    public static String cannotReply(String l) { return pick(l, Key.CANNOT_REPLY, "इस संदेश का जवाब यहाँ से नहीं जा सकता।", "I can't reply to this message from here."); }
    public static String cancelled(String l) { return pick(l, Key.CANCELLED, "ठीक है, कुछ नहीं भेजा।", "Okay, nothing was sent."); }
    public static String hello(String l) { return pick(l, Key.HELLO, "नमस्ते! मैं ApnaCall हूँ। परिवार के संदेश मैं आपको पढ़कर सुनाऊँगी।", "Hello! I'm ApnaCall. I'll read your family's messages to you."); }

    public static String readPaper(String l) { return pick(l, Key.READ_PAPER, "कागज़ पढ़वाइए", "Read a paper"); }
    public static String pickPhoto(String l) { return pick(l, Key.PICK_PHOTO, "फ़ोटो चुनिए", "Choose a photo"); }
    public static String readingPhoto(String l) { return pick(l, Key.READING_PHOTO, "फ़ोटो पढ़ रही हूँ, एक पल…", "Reading the photo. One moment…"); }
    public static String noWriting(String l) { return pick(l, Key.NO_WRITING, "इस फ़ोटो में मुझे कुछ लिखा हुआ नहीं मिला। अच्छी रोशनी में फिर से फ़ोटो लीजिए।", "I couldn't find any writing in this photo. Please take it again in good light."); }
    public static String latest(String l) { return pick(l, Key.LATEST, "नया संदेश", "Latest message"); }
    public static String callFamily(String l) { return pick(l, Key.CALL_FAMILY, "परिवार को कॉल करें", "Call your family"); }
    public static String paper(String l) { return pick(l, Key.PAPER, "कागज़ की फ़ोटो", "Photo of a paper"); }

    /** A contact name fit to be spoken: emoji and other symbols removed, e.g. "Mom 👵" -> "Mom". */
    static String spokenName(String name) {
        StringBuilder b = new StringBuilder();
        name.codePoints().forEach(cp -> {
            int t = Character.getType(cp);
            boolean symbol = t == Character.OTHER_SYMBOL || t == Character.SURROGATE || t == Character.MODIFIER_SYMBOL
                    || cp == 0x200D || cp == 0xFE0F || (cp >= 0x1F000 && cp <= 0x1FAFF);
            if (!symbol) b.appendCodePoint(cp);
        });
        String s = b.toString().trim().replaceAll("\\s+", " ");
        return s.isEmpty() ? name : s;
    }

    public static String messageFrom(String l, String sender) {
        sender = spokenName(sender);
        if (hindi(l)) return sender + " का संदेश आया है।";
        String t = table(l, Key.NEW_MESSAGE);
        return t != null ? sender + ": " + t : "Message from " + sender + ".";
    }

    public static String confirmReply(String l, String sender, String reply) {
        sender = spokenName(sender);
        if (hindi(l)) return sender + " को यह भेजूँ? \"" + reply + "\"। भेजना है तो हरा बटन दबाइए।";
        String yours = table(l, Key.YOUR_REPLY), ask = table(l, Key.ASK_SEND);
        if (yours != null && ask != null) return sender + ". " + yours + ": \"" + reply + "\". " + ask;
        return "Send this to " + sender + "? \"" + reply + "\". Tap the green button to send.";
    }

    public static String callButton(String l, String name) {
        name = spokenName(name);
        if (hindi(l)) return name + " को कॉल करें";
        String t = table(l, Key.CALL_BUTTON);
        return t != null ? name + " · " + t : "Call " + name;
    }

    public static String callYes(String l) { return pick(l, Key.CALL_YES, "हाँ, कॉल करो", "Yes, call"); }
    public static String whoToCall(String l) { return pick(l, Key.WHO_TO_CALL, "किसको कॉल करना है? नाम बोलिए।", "Who should I call? Please say the name."); }

    public static String askCall(String l, String name) {
        name = spokenName(name);
        if (hindi(l)) return name + " को कॉल करूँ? हरा बटन दबाइए।";
        String t = table(l, Key.ASK_CALL);
        return t != null ? name + ". " + t : "Call " + name + "? Tap the green button to call.";
    }

    public static String calling(String l, String name) {
        name = spokenName(name);
        if (hindi(l)) return name + " को कॉल लगा रही हूँ।";
        String t = table(l, Key.CALLING);
        return t != null ? name + ": " + t : "Calling " + name + ".";
    }

    /** The gentle suggestion after a message, e.g. "Mom से बात किए 3 दिन हो गए।" */
    public static String nudge(String l, String name, int days) {
        name = spokenName(name);
        if (hindi(l)) return name + " से बात किए " + days + " दिन हो गए।";
        String t = table(l, Key.NUDGE);
        return t != null ? name + ": " + t : "It's been " + days + " days since you talked to " + name + ".";
    }

    public static String noContact(String l, String name) {
        name = spokenName(name);
        if (hindi(l)) return name + " का नंबर फ़ोन में नहीं मिला।";
        String t = table(l, Key.NO_CONTACT);
        return t != null ? name + ": " + t : "I couldn't find " + name + " in your phone.";
    }

    public static String sent(String l, String sender) {
        sender = spokenName(sender);
        if (hindi(l)) return sender + " को भेज दिया।";
        String t = table(l, Key.SENT);
        return t != null ? sender + ": " + t : "Sent to " + sender + ".";
    }

    /** After a paper is read: offer to send its photo to a family member, e.g. "Mom को यह फ़ोटो WhatsApp पर भेजूँ?" */
    public static String askShare(String l, String name) {
        name = spokenName(name);
        if (hindi(l)) return name + " को यह फ़ोटो WhatsApp पर भेजूँ? हरा बटन दबाइए।";
        String t = table(l, Key.ASK_SHARE);
        return t != null ? name + ". " + t : "Send this photo to " + name + " on WhatsApp? Tap the green button.";
    }

    public static String sharing(String l, String name) {
        name = spokenName(name);
        if (hindi(l)) return name + " की WhatsApp चैट खुल रही है। वहाँ हरा भेजें बटन दबाइए।";
        String t = table(l, Key.SHARING);
        return t != null ? name + ": " + t : "Opening " + name + "'s WhatsApp chat. Tap the green send button there.";
    }
}
