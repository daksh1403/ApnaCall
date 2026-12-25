package dev.daksh.apnacall;

/** Everything ApnaCall says or shows, in Hindi for hi-IN and simple English otherwise. */
public final class Phrases {

    private Phrases() {}

    private static boolean hindi(String lang) {
        return lang != null && lang.startsWith("hi");
    }

    public static String talk(String l) { return hindi(l) ? "🎤 बोलिए" : "🎤 Talk"; }
    public static String stop(String l) { return hindi(l) ? "⏹ बस, हो गया" : "⏹ Done"; }
    public static String sendButton(String l) { return hindi(l) ? "✅ हाँ, भेजो" : "✅ Yes, send"; }
    public static String cancelButton(String l) { return hindi(l) ? "❌ नहीं, रहने दो" : "❌ No, cancel"; }
    public static String tapToTalk(String l) { return hindi(l) ? "बोलने के लिए बड़ा बटन दबाइए।" : "Tap the big button to talk."; }
    public static String listening(String l) { return hindi(l) ? "सुन रही हूँ… बोलकर फिर बटन दबाइए।" : "Listening… tap again when you finish."; }
    public static String thinking(String l) { return hindi(l) ? "एक पल…" : "One moment…"; }
    public static String speaking(String l) { return hindi(l) ? "सुनाया जा रहा है…" : "Reading it out…"; }
    public static String didNotHear(String l) { return hindi(l) ? "माफ़ कीजिए, मैं सुन नहीं पाई। फिर से बोलिए।" : "Sorry, I didn't catch that. Please say it again."; }
    public static String noMessage(String l) { return hindi(l) ? "अभी परिवार से कोई नया संदेश नहीं है।" : "No new family message yet."; }
    public static String cannotReply(String l) { return hindi(l) ? "इस संदेश का जवाब यहाँ से नहीं जा सकता।" : "I can't reply to this message from here."; }
    public static String cancelled(String l) { return hindi(l) ? "ठीक है, कुछ नहीं भेजा।" : "Okay, nothing was sent."; }
    public static String hello(String l) { return hindi(l) ? "नमस्ते! मैं ApnaCall हूँ। परिवार के संदेश मैं आपको पढ़कर सुनाऊँगी।" : "Hello! I'm ApnaCall. I'll read your family's messages to you."; }

    public static String messageFrom(String l, String sender) {
        return hindi(l) ? sender + " का संदेश आया है।" : "Message from " + sender + ".";
    }

    public static String confirmReply(String l, String sender, String reply) {
        return hindi(l)
                ? sender + " को यह भेजूँ? \"" + reply + "\"। भेजना है तो हरा बटन दबाइए।"
                : "Send this to " + sender + "? \"" + reply + "\". Tap the green button to send.";
    }

    public static String sent(String l, String sender) {
        return hindi(l) ? sender + " को भेज दिया।" : "Sent to " + sender + ".";
    }
}
