package dev.daksh.apnacall;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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
    public void replySendsTheElderWordsNotTheModels() throws Exception {
        // Even if a model put its own text in the arguments, only what was spoken is sent.
        JSONObject msg = new JSONObject().put("content", JSONObject.NULL).put("tool_calls", new JSONArray().put(
                new JSONObject().put("id", "c1").put("type", "function").put("function", new JSONObject()
                        .put("name", "reply_to_family")
                        .put("arguments", "{\"message\":\"Haan kha liya. Aap bhi kha lo.\"}"))));
        Assistant.Decision d = Assistant.parse(msg, "हम्म, हाँ खा लिया।");
        assertEquals(Assistant.Kind.REPLY, d.kind());
        assertEquals("हाँ खा लिया।", d.text());
    }

    @Test
    public void plainTextFromTheModelStillMeansReplyWithConfirmation() throws Exception {
        JSONObject msg = new JSONObject().put("content", "सुनकर अच्छा लगा। अपना ख्याल रखिएगा।");
        Assistant.Decision d = Assistant.parse(msg, "हाँ, छह बजे ठीक है");
        assertEquals(Assistant.Kind.REPLY, d.kind());
        assertEquals("हाँ, छह बजे ठीक है", d.text());
    }

    @Test
    public void readAgainTool() throws Exception {
        JSONObject msg = new JSONObject().put("tool_calls", new JSONArray().put(
                new JSONObject().put("function", new JSONObject().put("name", "read_message_again").put("arguments", "{}"))));
        assertEquals(Assistant.Kind.READ_AGAIN, Assistant.parse(msg, "फिर से सुनाओ").kind());
    }

    @Test
    public void fillerIsDroppedOnlyAtTheStart() {
        assertEquals("yes, six is fine", Assistant.clean("Hmm, umm yes, six is fine"));
        assertEquals("हाँ हम्म ठीक है", Assistant.clean("हाँ हम्म ठीक है"));
        assertEquals("हम्म", Assistant.clean("हम्म"));  // never send an empty reply
        assertEquals("हम कल आएँगे", Assistant.clean("हम कल आएँगे"));  // "हम" means "we"
        assertEquals("okay", Assistant.clean("Hmmm okay"));
        assertEquals("humble pie", Assistant.clean("humble pie"));  // only whole filler words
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

    @Test
    public void spokenNamesDropEmoji() {
        assertEquals("Mom", Phrases.spokenName("Mom 👵"));
        assertEquals("Health Ministry", Phrases.spokenName("Health Ministry 🏥"));
        assertEquals("माँ", Phrases.spokenName("माँ ❤️"));
        assertTrue(Phrases.sent("hi-IN", "Mom 👩").startsWith("Mom को"));
    }

    @Test
    public void ownSentLinesAreNeverTreatedAsFamily() {
        // WhatsApp lists the user's own replies with no sender.
        assertFalse(FamilyListener.isFromFamilySide(null, "Haan kha liya."));
        assertFalse(FamilyListener.isFromFamilySide("", "Haan kha liya."));
        assertFalse(FamilyListener.isFromFamilySide("Mom", ""));
        assertTrue(FamilyListener.isFromFamilySide("Mom", "Khana kha liya?"));
    }

    private static JSONObject toolCall(String name, String args) throws Exception {
        return new JSONObject().put("tool_calls", new JSONArray().put(
                new JSONObject().put("function", new JSONObject().put("name", name).put("arguments", args))));
    }

    @Test
    public void callToolNamesWhoToCall() throws Exception {
        Assistant.Decision d = Assistant.parse(toolCall("call_family", "{\"who\": \"Rahul\"}"), "राहुल को फ़ोन लगाओ");
        assertEquals(Assistant.Kind.CALL, d.kind());
        assertEquals("Rahul", d.text());
        // Unreadable arguments still mean a call; the name then falls back to the latest sender.
        assertEquals(Assistant.Kind.CALL, Assistant.parse(toolCall("call_family", "not json"), "call kar do").kind());
    }

    @Test
    public void callOnlyGoesToSomeoneOnTheFamilyList() {
        Family f = new Family("Mom 👩, Rahul");
        assertEquals("Rahul", Caller.resolve("rahul", "Mom", f));
        assertEquals("Mom 👩", Caller.resolve(null, "Mom", f));          // no name said: the sender
        assertEquals("Mom 👩", Caller.resolve("Bank Helpline", "Mom", f)); // never a stranger
        assertNull(Caller.resolve("Bank Helpline", "Unknown Number", f));
        assertNull(Caller.resolve(null, null, f));
        assertEquals(Arrays.asList("Mom 👩", "Rahul"), f.names());
    }

    @Test
    public void nudgeAfterTwoQuietDaysAtMostOncePerDay() {
        long day = Nudge.DAY, now = 100 * day;
        assertFalse(Nudge.due(0, 0, now));                 // never heard from them: no nudge
        assertFalse(Nudge.due(now - day, 0, now));          // talked yesterday
        assertTrue(Nudge.due(now - 2 * day, 0, now));       // two quiet days
        assertEquals(3, Nudge.days(now - 3 * day - 5, now));
        assertFalse(Nudge.due(now - 5 * day, now - day / 2, now)); // already nudged today
        assertTrue(Nudge.due(now - 5 * day, now - day, now));
    }

    @Test
    public void callPhrasesKeepTheNameOutsideTranslation() {
        assertEquals("📞 Mom को कॉल करें", Phrases.callButton("hi-IN", "Mom 👩"));
        assertEquals("Mom से बात किए 3 दिन हो गए।", Phrases.nudge("hi-IN", "Mom", 3));
        assertTrue(Phrases.askCall("ta-IN", "Ravi").startsWith("Ravi. "));
        assertTrue(Phrases.calling("bn-IN", "Ravi").startsWith("Ravi: "));
        assertEquals("📞 Call Ravi", Phrases.callButton("en-IN", "Ravi"));
    }

    @Test
    public void paperTextLosesMarkdownButKeepsWhatIsWritten() {
        String md = "## City Clinic - Prescription\n\nPatient: Mr. Sharma Age: 68\n\n"
                + "- **Tab Metformin 500 mg** after dinner\n| Item | Rs |\n|---|---|\n| Fee | 300 |\n<!-- page 1 -->";
        String plain = Reader.plain(md);
        assertFalse(plain.contains("#"));
        assertFalse(plain.contains("**"));
        assertFalse(plain.contains("|"));
        assertFalse(plain.contains("page 1"));
        assertTrue(plain.contains("City Clinic - Prescription"));
        assertTrue(plain.contains("Tab Metformin 500 mg after dinner"));
        assertTrue(plain.contains("Fee 300"));
    }

    @Test
    public void aPhotoWithoutWritingIsNotExplained() throws Exception {
        assertFalse(Reader.hasWriting(Reader.plain("")));
        assertFalse(Reader.hasWriting(Reader.plain("## \n| | |\n12 3")));
        assertTrue(Reader.hasWriting("बिजली बिल"));
        assertNull(new Reader(null).explain("  \n", "hi-IN"));  // never calls the model
    }

    @Test
    public void paperIsExplainedInTheEldersLanguage() throws Exception {
        assertEquals("Tamil", Reader.languageName("ta-IN"));
        assertEquals("Odia", Reader.languageName("od-IN"));
        JSONArray m = Reader.messages("x".repeat(Reader.MAX_CHARS + 500), "mr-IN");
        assertTrue(m.getJSONObject(0).getString("content").contains("simple spoken Marathi"));
        assertTrue(m.getJSONObject(0).getString("content").contains("Do not add advice"));
        assertTrue(m.getJSONObject(1).getString("content").length() < Reader.MAX_CHARS + 50);
    }

    @Test
    public void documentResultZipGivesItsMarkdown() throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(bytes)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("manifest.json"));
            zip.write("{}".getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new java.util.zip.ZipEntry("photo.jpg/photo.md"));
            zip.write("## बिल\nRs 450".getBytes(StandardCharsets.UTF_8));
        }
        assertEquals("## बिल\nRs 450", SarvamClient.markdownIn(bytes.toByteArray()));
        assertEquals("", SarvamClient.markdownIn(new java.io.ByteArrayOutputStream().toByteArray()));
    }

    @Test
    public void bigPhotosAreShrunkButStaySharp() {
        assertEquals(1, Photo.sampleSize(1600, 1200));
        assertEquals(2, Photo.sampleSize(4000, 3000));
        assertEquals(4, Photo.sampleSize(8160, 6120));  // 50 MP on the S24 Ultra
    }

    @Test
    public void photoPhrasesExistInEveryLanguage() {
        for (String l : Phrases.LANGUAGES) {
            assertFalse(Phrases.readPaper(l).isBlank());
            assertFalse(Phrases.noWriting(l).isBlank());
            assertFalse(Phrases.callFamily(l).isBlank());
        }
    }
}
