package dev.daksh.apnacall;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Plain HTTP client for the Sarvam APIs ApnaCall uses:
 * Bulbul (text to speech), Saaras (speech to text), Sarvam 105B (chat + tool calls),
 * Sarvam Translate and Mayura (translation), and Document AI (reading photos of paper).
 * No SDK, so the app has no third-party dependencies.
 */
public final class SarvamClient {

    static final String BASE = "https://api.sarvam.ai";
    static final String TTS_MODEL = "bulbul:v3";
    static final String TTS_SPEAKER = "priya";
    static final String STT_MODEL = "saaras:v4";
    static final String CHAT_MODEL = "sarvam-105b";
    static final String TRANSLATE_MODEL = "sarvam-translate:v1";
    static final String DETECT_MODEL = "mayura:v1";
    static final String DOC_JOBS = "/doc-ai/v1/job/";

    private final String apiKey;

    public SarvamClient(String apiKey) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IllegalArgumentException("Sarvam API key is missing");
        }
        this.apiKey = apiKey.trim();
    }

    /** Bulbul: speaks text and returns WAV bytes. Slightly slower pace for older listeners. */
    public byte[] speak(String text, String languageCode) throws IOException {
        try {
            JSONObject body = new JSONObject()
                    .put("text", text)
                    .put("language_code", languageCode)
                    .put("model", TTS_MODEL)
                    .put("speaker", TTS_SPEAKER)
                    .put("pace", 0.9)
                    .put("speech_sample_rate", 22050)
                    .put("output_audio_codec", "wav");
            JSONObject res = postJson("/text-to-speech", body);
            JSONArray audios = res.getJSONArray("audios");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int i = 0; i < audios.length(); i++) {
                out.write(Base64.decode(audios.getString(i), Base64.DEFAULT));
            }
            return out.toByteArray();
        } catch (JSONException e) {
            throw new IOException("Bad text-to-speech response", e);
        }
    }

    /** Saaras: transcribes up to 30 s of WAV audio. Language is auto-detected. */
    public Transcript transcribe(byte[] wav) throws IOException {
        String boundary = "apnacall-" + UUID.randomUUID();
        ByteArrayOutputStream form = new ByteArrayOutputStream();
        addField(form, boundary, "model", STT_MODEL);
        addField(form, boundary, "mode", "transcribe");
        addField(form, boundary, "language_code", "unknown");
        form.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\n"
                + "Content-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        form.write(wav);
        form.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        String raw = post("/speech-to-text", "multipart/form-data; boundary=" + boundary, form.toByteArray());
        try {
            JSONObject res = new JSONObject(raw);
            return new Transcript(res.optString("transcript", ""), res.optString("language_code", ""));
        } catch (JSONException e) {
            throw new IOException("Bad speech-to-text response", e);
        }
    }

    /**
     * Translates a family message into the elder's language. Text in Latin letters (English or
     * Hindi typed in English letters) goes to Sarvam Translate as en-IN, which keeps the meaning and
     * gives plain Hindi. Other scripts go to Mayura, which detects the source language itself.
     */
    public String translate(String text, String target) throws IOException {
        boolean latin = Script.matches(text, "en-IN");
        try {
            JSONObject body = new JSONObject()
                    .put("input", text)
                    .put("target_language_code", target);
            if (latin) {
                body.put("source_language_code", "en-IN").put("model", TRANSLATE_MODEL);
            } else {
                body.put("source_language_code", "auto").put("model", DETECT_MODEL).put("mode", "formal");
            }
            return postJson("/translate", body).getString("translated_text");
        } catch (JSONException e) {
            throw new IOException("Bad translate response", e);
        }
    }

    /**
     * Document AI: reads the writing in a photo (printed or handwritten, any Indian language or
     * English) and returns it as Markdown. Parse is a job: start it, wait until it finishes, then
     * download a ZIP that holds the Markdown file. A one-page photo takes about a second.
     */
    public String readDocument(byte[] jpeg) throws IOException {
        String boundary = "apnacall-" + UUID.randomUUID();
        ByteArrayOutputStream form = new ByteArrayOutputStream();
        addField(form, boundary, "output_format", "md");
        addField(form, boundary, "content_type", "mixed");
        form.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"photo.jpg\"\r\n"
                + "Content-Type: image/jpeg\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        form.write(jpeg);
        form.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        try {
            String job = new JSONObject(post(DOC_JOBS + "parse", "multipart/form-data; boundary=" + boundary,
                    form.toByteArray())).getString("job_id");
            long deadline = System.currentTimeMillis() + 60_000;
            while (true) {
                JSONObject status = new JSONObject(get(DOC_JOBS + job + "/status"));
                String state = status.optString("status");
                if (state.equals("completed") || state.equals("partially_completed")) break;
                if (state.equals("failed") || state.equals("rejected")) {
                    throw new IOException("Document AI could not read the photo: " + status.optJSONObject("error"));
                }
                if (System.currentTimeMillis() > deadline) throw new IOException("Document AI took too long");
                Thread.sleep(700);
            }
            String url = new JSONObject(get(DOC_JOBS + job + "/download-url")).getString("url");
            return markdownIn(download(url));
        } catch (JSONException e) {
            throw new IOException("Bad Document AI response", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Stopped while reading the photo", e);
        }
    }

    /** The first Markdown file in a Document AI result ZIP, or "" if it has none. */
    static String markdownIn(byte[] zip) throws IOException {
        try (ZipInputStream in = new ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                if (!e.isDirectory() && e.getName().endsWith(".md")) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                    return out.toString("UTF-8");
                }
            }
        }
        return "";
    }

    /** Sarvam 105B chat completion with OpenAI-style tools. Returns the first choice's message. */
    public JSONObject chat(JSONArray messages, JSONArray tools) throws IOException {
        return chat(messages, tools, 256);
    }

    /** Sarvam 105B chat completion, allowing up to maxTokens in the answer. */
    public JSONObject chat(JSONArray messages, JSONArray tools, int maxTokens) throws IOException {
        try {
            JSONObject body = new JSONObject()
                    .put("model", CHAT_MODEL)
                    .put("messages", messages)
                    .put("temperature", 0.0)
                    // null turns thinking off: the choice is simple, and thinking took ~2.7 s and
                    // sometimes used up every token before answering.
                    .put("reasoning_effort", JSONObject.NULL)
                    .put("max_tokens", maxTokens);
            if (tools != null) {
                body.put("tools", tools).put("tool_choice", "required");
            }
            JSONObject res = postJson("/v1/chat/completions", body);
            return res.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
        } catch (JSONException e) {
            throw new IOException("Bad chat response", e);
        }
    }

    public record Transcript(String text, String languageCode) {}

    private JSONObject postJson(String path, JSONObject body) throws IOException, JSONException {
        String raw = post(path, "application/json", body.toString().getBytes(StandardCharsets.UTF_8));
        return new JSONObject(raw);
    }

    private String post(String path, String contentType, byte[] payload) throws IOException {
        return request("POST", path, contentType, payload);
    }

    private String get(String path) throws IOException {
        return request("GET", path, null, null);
    }

    /** Downloads a presigned result link. It carries its own access, so the API key is not sent. */
    private static byte[] download(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(30_000);
        int code = conn.getResponseCode();
        if (code >= 400) throw new IOException("Document AI download returned HTTP " + code);
        byte[] body = readAll(conn.getInputStream());
        conn.disconnect();
        return body;
    }

    private String request(String method, String path, String contentType, byte[] payload) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(BASE + path).openConnection();
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(45_000);
        conn.setRequestMethod(method);
        conn.setRequestProperty("api-subscription-key", apiKey);
        // Chat documents Bearer auth too. Document AI refuses a request that carries both.
        if (path.startsWith("/v1/")) conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        if (payload != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", contentType);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
        }
        int code = conn.getResponseCode();
        InputStream in = code < 400 ? conn.getInputStream() : conn.getErrorStream();
        String text = in == null ? "" : new String(readAll(in), StandardCharsets.UTF_8);
        conn.disconnect();
        if (code >= 400) {
            throw new IOException("Sarvam " + path + " returned HTTP " + code + ": " + truncate(text, 300));
        }
        return text;
    }

    private static void addField(ByteArrayOutputStream form, String boundary, String name, String value)
            throws IOException {
        form.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
