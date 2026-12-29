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
        assertEquals("Mom को कॉल करें", Phrases.callButton("hi-IN", "Mom 👩"));
        assertEquals("Mom से बात किए 3 दिन हो गए।", Phrases.nudge("hi-IN", "Mom", 3));
        assertTrue(Phrases.askCall("ta-IN", "Ravi").startsWith("Ravi. "));
        assertTrue(Phrases.calling("bn-IN", "Ravi").startsWith("Ravi: "));
        assertEquals("Call Ravi", Phrases.callButton("en-IN", "Ravi"));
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
    public void paperIsReadAsFactsNotFreeText() throws Exception {
        assertEquals("Tamil", Reader.languageName("ta-IN"));
        assertEquals("Odia", Reader.languageName("od-IN"));
        JSONArray m = Reader.messages("x".repeat(Reader.MAX_CHARS + 500));
        String system = m.getJSONObject(0).getString("content");
        assertTrue(system.contains("Return only JSON"));
        assertTrue(system.contains("is_real_medicine"));
        assertTrue(system.contains("Never fill a field from what is usual"));
        assertTrue(m.getJSONObject(1).getString("content").length() < Reader.MAX_CHARS + 50);
    }

    @Test
    public void prescriptionShortFormsAreSaidInPlainWords() {
        assertEquals("once a day", Paper.howOften("i OD x 10 /7"));
        assertEquals("twice a day", Paper.howOften("1 tab BD"));
        assertEquals("three times a day", Paper.howOften("TDS"));
        assertEquals("in the morning and night", Paper.howOften("1-0-1"));
        assertEquals("after breakfast", Paper.howOften("after breakfast"));
        assertNull(Paper.howOften("unito"));
        assertEquals("10 days", Paper.howLong("x 10 /7"));
        assertEquals("3 months", Paper.howLong("Qty x 3 /12"));
        assertEquals("2 weeks", Paper.howLong("2 weeks"));
        assertNull(Paper.howLong("1 ca/r."));
    }

    @Test
    public void onlyWhatIsWrittenIsSaid() {
        Paper p = Paper.parse("```json\n{\"kind\":\"prescription\",\"from\":\"City Clinic\",\"date\":\"\","
                + "\"medicines\":[{\"as_written\":\"Calcium Sandoz\",\"is_real_medicine\":true,\"dose\":\"\",\"how_often\":\"i OD\",\"how_long\":\"x 10/7\"},"
                + "{\"as_written\":\"Clotrimazole\",\"is_real_medicine\":true,\"dose\":\"500mg\",\"how_often\":\"\",\"how_long\":\"\"}],\"summary\":[]}\n```");
        assertNotNull(p);
        String said = p.speech();
        assertTrue(said, said.startsWith("This is a prescription from City Clinic."));
        assertTrue(said, said.contains("The first medicine is Calcium Sandoz. Take it once a day, for 10 days."));
        // Nothing is said about how often or how long when the paper does not say it.
        assertTrue(said, said.endsWith("The second medicine is Clotrimazole, 500mg."));
    }

    @Test
    public void aMisreadMedicineIsNeverSaid() {
        Paper p = Paper.parse("{\"kind\":\"prescription\",\"medicines\":[{\"as_written\":\"do Lefzat\",\"is_real_medicine\":false,"
                + "\"dose\":\"2 uds\",\"how_often\":\"\",\"how_long\":\"\"},"
                + "{\"as_written\":\"Clotrimazole\",\"is_real_medicine\":true,\"dose\":\"500mg\",\"how_often\":\"unito\",\"how_long\":\"\"}]}");
        String said = p.speech();
        assertFalse(said, said.contains("Lefzat"));
        assertFalse(said, said.contains("unito"));
        assertTrue(said, said.contains("The first medicine is Clotrimazole, 500mg. How to take it is hard to read. Some other medicine names are hard to read."));
        assertTrue(said, said.contains("How to take it is hard to read."));
        assertTrue(said, said.endsWith("Please check it with the doctor or the chemist."));
    }

    @Test
    public void factsMustBeOnThePaper() {
        String source = "F.C.T. HEALTH SERVICES, ABUJA\nPatient's No. 13 We 06\nTabs Calcium sandoz i OD x 10 /7\nTOTAL 400";
        Paper p = Paper.parse("{\"kind\":\"prescription\",\"from\":\"F.C.T. Health Services, Abuja\",\"date\":\"13 Dec 06\","
                + "\"medicines\":[{\"as_written\":\"Tabs Calcium sandoz\",\"is_real_medicine\":true,\"dose\":\"OD\",\"how_often\":\"x 10 /7\",\"how_long\":\"\"},"
                + "{\"as_written\":\"Paracetamol\",\"is_real_medicine\":true,\"dose\":\"\",\"how_often\":\"BD\",\"how_long\":\"\"}]}", source);
        String said = p.speech();
        // The date was made up from the patient number, so it is left out.
        assertTrue(said, said.startsWith("This is a prescription from F.C.T. Health Services, Abuja."));
        // The fields were mixed up by the model, but the instructions are still read right.
        assertTrue(said, said.contains("The first medicine is Calcium sandoz. Take it once a day, for 10 days."));
        // A medicine that is not on the paper is never named.
        assertTrue(said, said.contains("Some other medicine names are hard to read."));
        assertFalse(said, said.contains("Paracetamol"));
    }

    @Test
    public void aMedicineWithNothingElseWrittenIsNotCalledUnclear() {
        Paper p = Paper.parse("{\"kind\":\"prescription\",\"medicines\":[{\"as_written\":\"Tab Metformin 500 mg\",\"is_real_medicine\":true,"
                + "\"dose\":\"500 mg\",\"how_often\":\"\",\"how_long\":\"\"}]}", "City Clinic\nTab Metformin 500 mg");
        assertEquals("This is a prescription. The first medicine is Metformin 500 mg.", p.speech());
    }

    @Test
    public void instructionsAreCutFromTheMedicineName() {
        Paper p = Paper.parse("{\"kind\":\"prescription\",\"medicines\":[{\"as_written\":\"Tabs Calcium sandoz i OD x 10 /7\",\"is_real_medicine\":true},"
                + "{\"as_written\":\"Calcuim + Vit D 800 IU Qty x 3 /12\",\"is_real_medicine\":true}]}");
        assertEquals("Calcium sandoz", p.medicines.get(0).spoken());
        assertEquals("Calcuim + Vit D 800 IU", p.medicines.get(1).spoken());
        assertEquals("This is a prescription. The first medicine is Calcium sandoz. Take it once a day, for 10 days. "
                + "The second medicine is Calcuim + Vit D 800 IU. Take it for 3 months.", p.speech());
    }

    @Test
    public void otherPapersUseTheirWrittenSummary() {
        Paper p = Paper.parse("{\"kind\":\"bill\",\"from\":\"TNEB\",\"date\":\"12 Jan 2027\",\"medicines\":[],"
                + "\"summary\":[\"The amount is Rs 1,240.\",\"Pay by 20 Jan 2027.\",\"a\",\"b\"]}");
        assertEquals("This is a bill from TNEB, dated 12 Jan 2027. The amount is Rs 1,240. Pay by 20 Jan 2027. a", p.speech());
        assertNull(Paper.parse("Sorry, I cannot read this."));
        assertTrue(Paper.looksLikeDate("30/1/19"));
        assertTrue(Paper.looksLikeDate("12 Jan 2027"));
        assertFalse(Paper.looksLikeDate("27 M A"));
        assertFalse(Paper.looksLikeDate("13 We 06"));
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

    @Test
    public void aPaperGoesToTheLatestFamilySenderElseTheFirstName() {
        Family f = new Family("Mom 👩, Rahul");
        assertEquals("Rahul", Share.to(f, new FamilyMessage("rahul", "hi", "com.whatsapp", 0, null, null)));
        assertEquals("Mom 👩", Share.to(f, new FamilyMessage("Unknown", "hi", "com.whatsapp", 0, null, null)));
        assertEquals("Mom 👩", Share.to(f, null));
        assertNull(Share.to(new Family(""), null));
    }

    @Test
    public void savedNumbersBecomeWhatsAppIds() {
        assertEquals("919876543210", Caller.whatsappId("+91 98765 43210"));
        assertEquals("919876543210", Caller.whatsappId("098765-43210"));
        assertEquals("919876543210", Caller.whatsappId("9876543210"));
        assertEquals("14155550100", Caller.whatsappId("+1 (415) 555-0100"));
        assertEquals("14155550100", Caller.whatsappId("0014155550100"));
        assertNull(Caller.whatsappId("12345"));
        assertNull(Caller.whatsappId(null));
    }

    @Test
    public void theShareOfferIsSaidInEveryLanguage() {
        for (String l : Phrases.LANGUAGES) {
            assertTrue(Phrases.askShare(l, "Mom 👩").contains("Mom") && !Phrases.askShare(l, "Mom 👩").contains("👩"));
            assertTrue(Phrases.sharing(l, "Mom").contains("Mom"));
        }
    }
}
