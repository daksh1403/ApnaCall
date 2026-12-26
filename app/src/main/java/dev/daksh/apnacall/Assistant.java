package dev.daksh.apnacall;

import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The "brain": Sarvam 105B decides what the elder wants: reply, hear the message again, or call
 * someone. It only chooses an action. The reply that is sent is always the elder's own words as
 * Saaras heard them, so the model can never add or change anything, and both a reply and a call
 * wait for the elder's yes.
 */
public final class Assistant {

    public enum Kind { REPLY, READ_AGAIN, CALL }

    /** What the elder asked for. For REPLY, text is the message to send; for CALL, who to call (may be null). */
    public record Decision(Kind kind, String text) {}

    static final String SYSTEM = String.join("\n",
            "You are ApnaCall. An elderly Indian parent has just spoken to the app.",
            "Decide what they want, and call exactly one tool:",
            "- call_family: they want the app to phone a family member now. If they only ask someone to call them later, or say they will call later, that is a reply.",
            "- read_message_again: they want to hear the latest message again, or ask what it said or who sent it.",
            "- reply_to_family: anything else. What they said is their answer to the latest message, and the app sends their own words.");

    /**
     * Leading filler sounds that should not be sent, e.g. "हम्म, हाँ खा लिया" -> "हाँ खा लिया".
     * Only the drawn-out "हम्म" counts: "हम" on its own means "we" and is kept.
     */
    private static final Pattern FILLER = Pattern.compile(
            "^(?:(?:हम्म+|उम्म+|अं+|hm+|um+|uh+|erm+)(?:[\\s,.।!?…]+|$))+", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static JSONArray tools(java.util.List<String> family) {
        try {
            JSONObject noArgs = new JSONObject().put("type", "object").put("properties", new JSONObject());
            JSONObject who = new JSONObject().put("type", "string")
                    .put("description", "Who to call. If they do not say a name, the sender of the latest message.");
            if (!family.isEmpty()) who.put("enum", new JSONArray(family));
            JSONObject callArgs = new JSONObject().put("type", "object")
                    .put("properties", new JSONObject().put("who", who))
                    .put("required", new JSONArray().put("who"));
            return new JSONArray()
                    .put(fn("call_family", "Start a call with a family member. The app asks for a yes first.", callArgs))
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

    /** latest may be null when no family message has come yet; the elder can still ask to call. */
    public Decision decide(String spoken, FamilyMessage latest, Family family) throws java.io.IOException {
        try {
            String context = "Family: " + String.join(", ", family.names()) + ". " + (latest == null
                    ? "No family message yet."
                    : "Latest family message, from " + latest.sender + ": \"" + latest.text + "\"");
            JSONArray messages = new JSONArray()
                    .put(new JSONObject().put("role", "system").put("content", SYSTEM))
                    .put(new JSONObject().put("role", "system").put("content", context))
                    .put(new JSONObject().put("role", "user").put("content", spoken));
            Decision d = parse(sarvam.chat(messages, tools(family.names())), spoken);
            if (d.kind() == Kind.CALL) {
                return new Decision(Kind.CALL, Caller.resolve(d.text(), latest == null ? null : latest.sender, family));
            }
            return d;
        } catch (JSONException e) {
            throw new java.io.IOException("Could not build the chat request", e);
        }
    }

    /**
     * Turns the model's message into a Decision. Anything other than a read_message_again or
     * call_family call counts as a reply, since every reply is read back and needs a yes first.
     * For a call, text is the raw name the model chose; {@link #decide} checks it against the family.
     */
    static Decision parse(JSONObject message, String spoken) throws JSONException {
        JSONArray calls = message.optJSONArray("tool_calls");
        if (calls != null && calls.length() > 0) {
            JSONObject fn = calls.getJSONObject(0).getJSONObject("function");
            String name = fn.optString("name");
            if ("read_message_again".equals(name)) return new Decision(Kind.READ_AGAIN, "");
            if ("call_family".equals(name)) {
                String who = null;
                try {
                    who = new JSONObject(fn.optString("arguments", "{}")).optString("who", null);
                } catch (JSONException ignored) {
                    // a call without a readable name falls back to the latest sender
                }
                return new Decision(Kind.CALL, who);
            }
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
