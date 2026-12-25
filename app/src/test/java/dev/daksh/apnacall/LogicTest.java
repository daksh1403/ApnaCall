package dev.daksh.apnacall;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import static org.junit.Assert.assertNotNull;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public class LogicTest {

    @Test
    public void familyMatchIgnoresCaseSpacingAndEmoji() {
        Family f = new Family("Mom 👩, Papa ,  राहुल");
        assertTrue(f.contains("mom"));
        assertTrue(f.contains("Mom 👩"));
        assertTrue(f.contains("  PAPA"));
        assertTrue(f.contains("राहुल"));
        assertFalse(f.contains("Mom's Office"));
        assertFalse(f.contains("Unknown Number"));
        assertFalse(f.contains(""));
        assertFalse(f.contains(null));
    }

    @Test
    public void emptyFamilyMatchesNobody() {
        Family f = new Family(" , ,");
        assertTrue(f.isEmpty());
        assertFalse(f.contains("Mom"));
    }

    @Test
    public void scriptCheckSkipsTranslationOnlyWhenAlreadyInLanguage() {
        assertTrue(Script.matches("क्या हम छह बजे बात करें?", "hi-IN"));
        assertFalse(Script.matches("Can we talk at six?", "hi-IN"));
        assertTrue(Script.matches("Can we talk at six?", "en-IN"));
        assertTrue(Script.matches("நலமா?", "ta-IN"));
        assertTrue(Script.matches("👍", "hi-IN"));
    }

    @Test
    public void wavHeaderIsValidPcm16Mono() {
        byte[] pcm = new byte[32_000];
        byte[] wav = Wav.fromPcm16(pcm, 16_000);
        assertEquals(44 + pcm.length, wav.length);
        assertArrayEquals("RIFF".getBytes(StandardCharsets.US_ASCII), Arrays.copyOfRange(wav, 0, 4));
        assertArrayEquals("WAVE".getBytes(StandardCharsets.US_ASCII), Arrays.copyOfRange(wav, 8, 12));
        assertEquals(16_000, (wav[24] & 0xff) | (wav[25] & 0xff) << 8 | (wav[26] & 0xff) << 16);
        assertEquals(1.0, Wav.seconds(pcm, 16_000), 1e-9);
    }

    @Test
    public void toolCallBecomesReplyDecision() throws Exception {
        JSONObject msg = new JSONObject().put("content", JSONObject.NULL).put("tool_calls", new JSONArray().put(
                new JSONObject().put("id", "c1").put("type", "function").put("function", new JSONObject()
                        .put("name", "reply_to_family")
                        .put("arguments", "{\"message\":\"Yes, let's talk at six.\"}"))));
        Assistant.Decision d = Assistant.parse(msg);
        assertEquals(Assistant.Kind.REPLY, d.kind());
        assertEquals("Yes, let's talk at six.", d.text());
    }

    @Test
    public void emptyReplyFallsBackToAnswerNotSend() throws Exception {
        JSONObject msg = new JSONObject().put("content", "").put("tool_calls", new JSONArray().put(
                new JSONObject().put("function", new JSONObject()
                        .put("name", "reply_to_family").put("arguments", "{\"message\":\"  \"}"))));
        assertEquals(Assistant.Kind.ANSWER, Assistant.parse(msg).kind());
    }

    @Test
    public void plainAnswerDropsThinking() throws Exception {
        JSONObject msg = new JSONObject().put("content", "<think>user greets</think> नमस्ते!");
        Assistant.Decision d = Assistant.parse(msg);
        assertEquals(Assistant.Kind.ANSWER, d.kind());
        assertEquals("नमस्ते!", d.text());
    }

    @Test
    public void readAgainTool() throws Exception {
        JSONObject msg = new JSONObject().put("tool_calls", new JSONArray().put(
                new JSONObject().put("function", new JSONObject().put("name", "read_message_again").put("arguments", "{}"))));
        assertEquals(Assistant.Kind.READ_AGAIN, Assistant.parse(msg).kind());
    }

    @Test
    public void everyLanguageHasAFullPhraseRow() {
        assertEquals(Phrases.LANGUAGES.length, Phrases.LANGUAGE_NAMES.length);
        for (String lang : Phrases.LANGUAGES) {
            String code = Phrases.code(lang);
            if (code.equals("hi") || code.equals("en")) continue;
            String[] row = PhraseTable.BY_LANGUAGE.get(code);
            assertNotNull("missing phrases for " + lang, row);
            assertEquals(PhraseTable.Key.values().length, row.length);
            for (String phrase : row) {
                assertFalse(phrase.isBlank());
                assertFalse("placeholder left in " + lang, phrase.contains("{"));
            }
        }
    }

    @Test
    public void namesStayOutsideTranslatedText() {
        String s = Phrases.confirmReply("ta-IN", "Ravi", "சரி");
        assertTrue(s.startsWith("Ravi. "));
        assertTrue(s.contains("\"சரி\""));
        assertEquals("Message from Ravi.", Phrases.messageFrom("en-IN", "Ravi"));
        assertTrue(Phrases.messageFrom("hi-IN", "Ravi").startsWith("Ravi का"));
    }
}
