package dev.daksh.apnacall;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.Settings.Secure;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * One big screen built for an older person: a large talk button, the latest family message,
 * and a clear Send / Cancel choice before anything goes out. Setup lives at the bottom.
 */
public class MainActivity extends Activity implements MessageStore.Listener {

    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final Recorder recorder = new Recorder();
    private Speaker speaker;

    private TextView messageView, statusView, logView;
    private Button talkButton, sendButton, cancelButton;
    private EditText keyField, familyField;
    private Spinner languagePicker;

    /** A reply waiting for the elder's yes. Only one at a time. */
    private volatile String pendingReply;
    private volatile FamilyMessage pendingFor;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        speaker = new Speaker(this);
        setContentView(buildUi());
        MessageStore.addListener(this);
        showLatest(MessageStore.latest());
    }

    @Override
    protected void onDestroy() {
        MessageStore.removeListener(this);
        speaker.release();
        work.shutdownNow();
        super.onDestroy();
    }

    // ---- Incoming family message: read it aloud ----

    @Override
    public void onFamilyMessage(FamilyMessage m) {
        runOnUiThread(() -> showLatest(m));
        work.execute(() -> readAloud(m));
    }

    private void readAloud(FamilyMessage m) {
        try {
            SarvamClient sarvam = client();
            String lang = Settings.language(this);
            String text = m.text;
            long t0 = System.currentTimeMillis();
            if (!Script.matches(text, lang)) {
                text = sarvam.translate(text, lang);
                log("Translate: " + (System.currentTimeMillis() - t0) + " ms");
            }
            String intro = Phrases.messageFrom(lang, m.sender);
            long t1 = System.currentTimeMillis();
            byte[] wav = sarvam.speak(intro + " " + text, lang);
            log("Bulbul speak: " + (System.currentTimeMillis() - t1) + " ms");
            status(Phrases.speaking(lang));
            speaker.playAndWait(wav);
            status(Phrases.tapToTalk(lang));
        } catch (Exception e) {
            fail(e);
        }
    }

    // ---- Elder talks: Saaras -> Sarvam 105B -> Bulbul confirmation ----

    private void onTalk() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        String lang = Settings.language(this);
        if (!recorder.isRecording()) {
            speaker.stop();  // never record ApnaCall's own voice
            recorder.start();
            talkButton.setText(Phrases.stop(lang));
            status(Phrases.listening(lang));
            return;
        }
        talkButton.setText(Phrases.talk(lang));
        status(Phrases.thinking(lang));
        work.execute(() -> {
            try {
                byte[] wav = recorder.stop();
                SarvamClient sarvam = client();
                long t0 = System.currentTimeMillis();
                SarvamClient.Transcript heard = sarvam.transcribe(wav);
                log("Saaras transcribe: " + (System.currentTimeMillis() - t0) + " ms → \"" + heard.text() + "\" (" + heard.languageCode() + ")");
                if (heard.text().isEmpty()) {
                    say(Phrases.didNotHear(lang));
                    return;
                }
                FamilyMessage latest = MessageStore.latest();
                if (latest == null) {
                    say(Phrases.noMessage(lang));
                    return;
                }
                long t1 = System.currentTimeMillis();
                Assistant.Decision d = new Assistant(sarvam).decide(heard.text(), latest);
                log("Sarvam 105B decide: " + (System.currentTimeMillis() - t1) + " ms → " + d.kind());
                switch (d.kind()) {
                    case REPLY -> {
                        if (!latest.canReply()) {
                            say(Phrases.cannotReply(lang));
                            return;
                        }
                        pendingReply = d.text();
                        pendingFor = latest;
                        runOnUiThread(() -> showConfirm(true));
                        say(Phrases.confirmReply(lang, latest.sender, d.text()));
                    }
                    case READ_AGAIN -> readAloud(latest);
                }
            } catch (Exception e) {
                fail(e);
            }
        });
    }

    // ---- Send only after an explicit yes ----

    private void onSend() {
        String text = pendingReply;
        FamilyMessage target = pendingFor;
        showConfirm(false);
        pendingReply = null;
        pendingFor = null;
        if (text == null || target == null || !target.canReply()) return;
        String lang = Settings.language(this);
        try {
            Intent fill = new Intent();
            Bundle results = new Bundle();
            results.putCharSequence(target.replyInput.getResultKey(), text);
            RemoteInput.addResultsToIntent(new RemoteInput[]{target.replyInput}, fill, results);
            target.replyAction.actionIntent.send(this, 0, fill);
            log("Sent reply to " + target.sender + ": \"" + text + "\"");
            work.execute(() -> say(Phrases.sent(lang, target.sender)));
        } catch (PendingIntent.CanceledException e) {
            work.execute(() -> say(Phrases.cannotReply(lang)));
        }
    }

    private void onCancel() {
        showConfirm(false);
        pendingReply = null;
        pendingFor = null;
        String lang = Settings.language(this);
        log("Cancelled. Nothing was sent.");
        work.execute(() -> say(Phrases.cancelled(lang)));
    }

    // ---- Helpers ----

    private SarvamClient client() {
        return new SarvamClient(Settings.apiKey(this));
    }

    /** Speaks a sentence with Bulbul and shows it on screen. Runs on the worker thread. */
    private void say(String sentence) {
        status(sentence);
        try {
            speaker.playAndWait(client().speak(sentence, Settings.language(this)));
        } catch (Exception e) {
            fail(e);
        }
    }

    private void fail(Exception e) {
        log("Error: " + e.getMessage());
        status("Something went wrong. Please try again.");
    }

    private void showLatest(FamilyMessage m) {
        if (m == null) {
            messageView.setText(Phrases.noMessage(Settings.language(this)));
        } else {
            messageView.setText(m.sender + ":\n" + m.text);
        }
    }

    private void showConfirm(boolean visible) {
        int v = visible ? View.VISIBLE : View.GONE;
        sendButton.setVisibility(v);
        cancelButton.setVisibility(v);
        if (visible && pendingReply != null) sendButton.setText(Phrases.sendButton(Settings.language(this)) + "\n\"" + pendingReply + "\"");
    }

    private void status(String s) {
        runOnUiThread(() -> statusView.setText(s));
    }

    private void log(String line) {
        runOnUiThread(() -> logView.append(line + "\n"));
    }

    private boolean listenerEnabled() {
        String flat = Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(new ComponentName(this, FamilyListener.class).flattenToString());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (logView != null && !listenerEnabled()) {
            status("Turn on notification access in Setup below so ApnaCall can hear family messages.");
        }
    }

    // ---- UI ----

    private View buildUi() {
        String lang = Settings.language(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);

        TextView title = text("ApnaCall", 30);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        messageView = text("", 24);
        messageView.setPadding(0, dp(16), 0, dp(16));
        root.addView(messageView);

        talkButton = bigButton(Phrases.talk(lang), v -> onTalk());
        root.addView(talkButton);

        sendButton = bigButton(Phrases.sendButton(lang), v -> onSend());
        cancelButton = bigButton(Phrases.cancelButton(lang), v -> onCancel());
        root.addView(sendButton);
        root.addView(cancelButton);
        showConfirm(false);

        statusView = text(Phrases.tapToTalk(lang), 20);
        statusView.setPadding(0, dp(12), 0, dp(12));
        root.addView(statusView);

        root.addView(text("Setup (for the family member who installs this)", 16));
        keyField = field("Sarvam API key", Settings.apiKey(this), true);
        familyField = field("Family names as saved in WhatsApp, comma separated", Settings.familyNames(this), false);
        languagePicker = new Spinner(this);
        ArrayAdapter<String> names = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Phrases.LANGUAGE_NAMES);
        names.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        languagePicker.setAdapter(names);
        languagePicker.setSelection(Math.max(0, java.util.Arrays.asList(Phrases.LANGUAGES).indexOf(lang)));
        root.addView(keyField);
        root.addView(familyField);
        root.addView(text("Language", 16));
        root.addView(languagePicker);
        root.addView(button("Save", v -> {
            String chosen = Phrases.LANGUAGES[languagePicker.getSelectedItemPosition()];
            boolean changed = !chosen.equals(Settings.language(this));
            Settings.save(this, keyField.getText().toString(), familyField.getText().toString(), chosen);
            log("Saved. Family: " + Settings.familyNames(this) + ". Language: " + chosen);
            if (changed) recreate();  // redraw the buttons in the new language
        }));
        root.addView(button("Turn on notification access", v ->
                startActivity(new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))));
        root.addView(button("Test voice", v -> work.execute(() -> say(Phrases.hello(Settings.language(this))))));

        logView = text("", 13);
        logView.setTypeface(Typeface.MONOSPACE);
        root.addView(logView);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        return scroll;
    }

    private TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        return t;
    }

    private Button bigButton(String label, View.OnClickListener l) {
        Button b = button(label, l);
        b.setTextSize(26);
        b.setMinHeight(dp(110));
        return b;
    }

    private Button button(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(l);
        return b;
    }

    private EditText field(String hint, String value, boolean secret) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        if (secret) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
