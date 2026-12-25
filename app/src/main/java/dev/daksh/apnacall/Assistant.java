package dev.daksh.apnacall;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The "brain": Sarvam 105B turns what the elder said into one action, using tool calls.
 * It never sends anything itself. The app always reads the reply back and waits for a yes.
 */
public final class Assistant {

    public enum Kind { REPLY, READ_AGAIN, ANSWER }

    /** What the elder asked for. For REPLY, text is the message to send. For ANSWER, text is spoken. */
    public record Decision(Kind kind, String text) {}

    static final String SYSTEM = String.join("\n",
            "You are ApnaCall, a gentle voice helper for an elderly Indian parent who finds smartphones hard.",
            "They talk to you in their own language. You help them answer messages from their family on WhatsApp.",
            "Rules:",
            "- If they want to answer the latest family message, call reply_to_family with the exact message to send.",
            "  Write it in the language the family member used, keep their meaning and warmth, and keep it short.",
            "- If they want to hear the message again, call read_message_again.",
            "- Otherwise answer in one or two short, simple sentences in the language they spoke.",
            "- Never invent messages, contacts or facts. If there is no family message yet, say so kindly.");

    static JSONArray tools() {
        try {
            return new JSONArray()
                    .put(fn("reply_to_family",
                            "Prepare a reply to the latest family message. The app reads it back and asks for a yes before sending.",
                            new JSONObject()
                                    .put("type", "object")
                                    .put("properties", new JSONObject().put("message", new JSONObject()
                                            .put("type", "string")
                                            .put("description", "The exact reply text to send.")))
                                    .put("required", new JSONArray().put("message"))))
                    .put(fn("read_message_again", "Read the latest family message aloud again.",
                            new JSONObject().put("type", "object").put("properties", new JSONObject())));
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
            String context = latest == null
                    ? "There is no family message yet."
                    : "Latest family message, from " + latest.sender + ": \"" + latest.text + "\"";
            JSONArray messages = new JSONArray()
                    .put(new JSONObject().put("role", "system").put("content", SYSTEM))
                    .put(new JSONObject().put("role", "system").put("content", context))
                    .put(new JSONObject().put("role", "user").put("content", spoken));
            return parse(sarvam.chat(messages, tools()));
        } catch (JSONException e) {
            throw new java.io.IOException("Could not build the chat request", e);
        }
    }

    /** Turns a chat message (with or without tool_calls) into a Decision. */
    static Decision parse(JSONObject message) throws JSONException {
        JSONArray calls = message.optJSONArray("tool_calls");
        if (calls != null && calls.length() > 0) {
            JSONObject fn = calls.getJSONObject(0).getJSONObject("function");
            String name = fn.optString("name");
            JSONObject args = new JSONObject(fn.optString("arguments", "{}").isEmpty() ? "{}" : fn.optString("arguments"));
            if ("reply_to_family".equals(name)) {
                String text = args.optString("message", "").trim();
                if (!text.isEmpty()) return new Decision(Kind.REPLY, text);
            } else if ("read_message_again".equals(name)) {
                return new Decision(Kind.READ_AGAIN, "");
            }
        }
        String content = message.isNull("content") ? "" : message.optString("content", "").trim();
        return new Decision(Kind.ANSWER, stripThinking(content));
    }

    /** Some reasoning models wrap their thoughts in <think> tags; never speak those aloud. */
    static String stripThinking(String s) {
        int end = s.lastIndexOf("</think>");
        return (end >= 0 ? s.substring(end + "</think>".length()) : s).trim();
    }

    private static JSONObject fn(String name, String description, JSONObject params) throws JSONException {
        return new JSONObject().put("type", "function").put("function", new JSONObject()
                .put("name", name).put("description", description).put("parameters", params));
    }
}
