package dev.daksh.apnacall;

import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The "brain": Sarvam 105B decides what the elder wants after hearing a family message.
 * It only chooses an action. The reply that is sent is always the elder's own words as Saaras
 * heard them, so the model can never add or change anything; the app still reads it back and
 * waits for a yes before sending.
 */
public final class Assistant {

    public enum Kind { REPLY, READ_AGAIN }

    /** What the elder asked for. For REPLY, text is the message to send. */
    public record Decision(Kind kind, String text) {}

    static final String SYSTEM = String.join("\n",
            "You are ApnaCall. An elderly Indian parent has just heard the latest WhatsApp message from their family and has spoken.",
            "Decide what they want, and call exactly one tool:",
            "- read_message_again: they want to hear the message again, or ask what it said or who sent it.",
            "- reply_to_family: anything else. What they said is their answer to the family member, and the app sends their own words.");

    /**
     * Leading filler sounds that should not be sent, e.g. "हम्म, हाँ खा लिया" -> "हाँ खा लिया".
     * Only the drawn-out "हम्म" counts: "हम" on its own means "we" and is kept.
     */
    private static final Pattern FILLER = Pattern.compile(
            "^(?:(?:हम्म+|उम्म+|अं+|hm+|um+|uh+|erm+)(?:[\\s,.।!?…]+|$))+", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static JSONArray tools() {
        try {
            JSONObject noArgs = new JSONObject().put("type", "object").put("properties", new JSONObject());
            return new JSONArray()
                    .put(fn("reply_to_family",
                            "Send what the parent just said as the reply. The app reads it back and asks for a yes first.",
                            noArgs))
                    .put(fn("read_message_again", "Read the latest family message aloud again.",
                            new JSONObject(noArgs.toString())));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private final SarvamClient sarvam;

    public Assistant(SarvamClient sarvam) {
        this.sarvam = sarvam;
    }

    public Decision decide(String spoken, FamilyMessage latest) throws java.io.IOException {
        try {
            JSONArray messages = new JSONArray()
                    .put(new JSONObject().put("role", "system").put("content", SYSTEM))
                    .put(new JSONObject().put("role", "system").put("content",
                            "Latest family message, from " + latest.sender + ": \"" + latest.text + "\""))
                    .put(new JSONObject().put("role", "user").put("content", spoken));
            return parse(sarvam.chat(messages, tools()), spoken);
        } catch (JSONException e) {
            throw new java.io.IOException("Could not build the chat request", e);
        }
    }

    /**
     * Turns the model's message into a Decision. Anything other than a read_message_again call
     * counts as a reply, since every reply is read back and needs a yes before it is sent.
     */
    static Decision parse(JSONObject message, String spoken) throws JSONException {
        JSONArray calls = message.optJSONArray("tool_calls");
        if (calls != null && calls.length() > 0) {
            String name = calls.getJSONObject(0).getJSONObject("function").optString("name");
            if ("read_message_again".equals(name)) return new Decision(Kind.READ_AGAIN, "");
        }
        return new Decision(Kind.REPLY, clean(spoken));
    }

    /** The elder's words without leading filler sounds. */
    static String clean(String spoken) {
        String s = FILLER.matcher(spoken.trim()).replaceFirst("").trim();
        return s.isEmpty() ? spoken.trim() : s;
    }

    private static JSONObject fn(String name, String description, JSONObject params) throws JSONException {
        return new JSONObject().put("type", "function").put("function", new JSONObject()
                .put("name", name).put("description", description).put("parameters", params));
    }
}
