package dev.daksh.apnacall;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings.Secure;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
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
 * One big screen built for an older person: the latest family message, a large talk button,
 * buttons to read a paper aloud from a photo, a big call row for each family member, and a
 * clear Yes / No choice before any reply is sent or any call is started by voice. Setup is
 * folded away at the bottom.
 */
public class MainActivity extends Activity implements MessageStore.Listener {

    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final Recorder recorder = new Recorder();
    private Speaker speaker;

    private TextView messageView, statusView, logView;
    private Button talkButton, sendButton, cancelButton;
    private EditText keyField, familyField;
    private Spinner languagePicker;

    private static final int ASK_MIC = 1, ASK_CONTACTS = 2;

    /** A reply or a call waiting for the elder's yes. Only one at a time. */
    private volatile String pendingReply;
    private volatile FamilyMessage pendingFor;
    private volatile String pendingCall;
    /** A call to start once the contacts permission is granted. */
    private volatile String callAfterPermission;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        speaker = new Speaker(this);
        setContentView(buildUi());
        MessageStore.addListener(this);
        showLatest(MessageStore.latest());
        readShared(getIntent());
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
            maybeNudge(m.sender);
        } catch (Exception e) {
            fail(e);
        }
    }

    /** After a message, offer to call the sender if they have not talked for a while. */
    private void maybeNudge(String sender) {
        Family family = new Family(Settings.familyNames(this));
        String name = family.canonical(sender);
        if (name == null) return;
        Settings.markSeen(this, name);
        long now = System.currentTimeMillis();
        long since = Settings.lastContact(this, name);
        if (!Nudge.due(since, Settings.lastNudge(this, name), now) || pendingReply != null) return;
        Settings.markNudged(this, name);
        String lang = Settings.language(this);
        log("Nudge: " + Nudge.days(since, now) + " days since the last call with " + name);
        pendingCall = name;
        runOnUiThread(() -> showConfirm(true));
        say(Phrases.nudge(lang, name, Nudge.days(since, now)) + " " + Phrases.askCall(lang, name));
    }

    // ---- Elder talks: Saaras -> Sarvam 105B -> Bulbul confirmation ----

    private void onTalk() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, ASK_MIC);
            return;
        }
        String lang = Settings.language(this);
        if (!recorder.isRecording()) {
            speaker.stop();  // never record ApnaCall's own voice
            clearPending();  // speaking again replaces any reply or call waiting for a yes
            recorder.start();
            paintTalk(true);
            status(Phrases.listening(lang));
            return;
        }
        paintTalk(false);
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
                Family family = new Family(Settings.familyNames(this));
                long t1 = System.currentTimeMillis();
                Assistant.Decision d = new Assistant(sarvam).decide(heard.text(), latest, family);
                log("Sarvam 105B decide: " + (System.currentTimeMillis() - t1) + " ms → " + d.kind()
                        + (d.kind() == Assistant.Kind.CALL ? " " + d.text() : ""));
                if (d.kind() == Assistant.Kind.CALL) {
                    if (d.text() == null) {
                        say(Phrases.whoToCall(lang));
                        return;
                    }
                    pendingCall = d.text();
                    runOnUiThread(() -> showConfirm(true));
                    say(Phrases.askCall(lang, d.text()));
                    return;
                }
                if (latest == null) {
                    say(Phrases.noMessage(lang));
                    return;
                }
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
                    default -> { }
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
        String call = pendingCall;
        clearPending();
        if (call != null) {
            startCall(call);
            return;
        }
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
        clearPending();
        String lang = Settings.language(this);
        log("Cancelled. Nothing was sent.");
        work.execute(() -> say(Phrases.cancelled(lang)));
    }

    // ---- Calls: WhatsApp first, the phone dialler if the contact has no WhatsApp ----

    /** Starts the call. A tap on a call button comes here directly; a spoken request comes after the yes. */
    private void startCall(String name) {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            callAfterPermission = name;
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, ASK_CONTACTS);
            return;
        }
        speaker.stop();
        String lang = Settings.language(this);
        work.execute(() -> {
            Caller.Call call = Caller.find(this, name);
            if (call == null) {
                log("No contact named " + name);
                say(Phrases.noContact(lang, name));
                return;
            }
            say(Phrases.calling(lang, name));
            runOnUiThread(() -> {
                try {
                    startActivity(call.intent());
                    Settings.markCalled(this, name);
                    log("Calling " + name + " by " + call.how());
                } catch (android.content.ActivityNotFoundException e) {
                    fail(e);
                }
            });
        });
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        if (code == ASK_CONTACTS) {
            String name = callAfterPermission;
            callAfterPermission = null;
            if (granted && name != null) startCall(name);
        }
    }

    // ---- Read a paper: Document AI reads the photo, Sarvam 105B explains it, Bulbul speaks ----

    private static final int TAKE_PHOTO = 10, CHOOSE_PHOTO = 11;

    private void onReadPaper() {
        Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(MediaStore.EXTRA_OUTPUT, PhotoProvider.PHOTO)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        camera.setClipData(ClipData.newRawUri("photo", PhotoProvider.PHOTO));
        try {
            startActivityForResult(camera, TAKE_PHOTO);
        } catch (android.content.ActivityNotFoundException e) {
            onPickPhoto();
        }
    }

    private void onPickPhoto() {
        Intent pick = android.os.Build.VERSION.SDK_INT >= 33
                ? new Intent(MediaStore.ACTION_PICK_IMAGES)
                : new Intent(Intent.ACTION_GET_CONTENT).setType("image/*");
        startActivityForResult(pick, CHOOSE_PHOTO);
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (result != RESULT_OK) return;
        if (code == TAKE_PHOTO) readPhoto(PhotoProvider.PHOTO);
        else if (code == CHOOSE_PHOTO && data != null && data.getData() != null) readPhoto(data.getData());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readShared(intent);
    }

    /** A photo shared to ApnaCall from WhatsApp or the gallery. */
    private void readShared(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String type = intent.getType();
        if (type == null || !type.startsWith("image/")) return;
        @SuppressWarnings("deprecation")
        android.net.Uri uri = android.os.Build.VERSION.SDK_INT >= 33
                ? intent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri.class)
                : intent.getParcelableExtra(Intent.EXTRA_STREAM);
        if (uri != null) readPhoto(uri);
        intent.setAction(Intent.ACTION_MAIN);  // read it once, not again after a rotation
    }

    private void readPhoto(android.net.Uri uri) {
        speaker.stop();
        clearPending();
        String lang = Settings.language(this);
        showPaper(Phrases.readingPhoto(lang));
        status(Phrases.readingPhoto(lang));
        work.execute(() -> {
            try {
                byte[] jpeg = Photo.jpeg(this, uri);
                SarvamClient sarvam = client();
                long t0 = System.currentTimeMillis();
                String markdown = sarvam.readDocument(jpeg);
                log("Document AI read: " + (System.currentTimeMillis() - t0) + " ms, " + markdown.length() + " chars from " + jpeg.length / 1024 + " KB");
                long t1 = System.currentTimeMillis();
                String said = new Reader(sarvam).explain(markdown, lang);
                log("Sarvam 105B explain: " + (System.currentTimeMillis() - t1) + " ms");
                if (said == null) {
                    runOnUiThread(() -> showPaper(Phrases.noWriting(lang)));
                    say(Phrases.noWriting(lang));
                    return;
                }
                runOnUiThread(() -> showPaper(said));
                say(said);
                status(Phrases.tapToTalk(lang));
            } catch (Exception e) {
                fail(e);
            }
        });
    }

    // ---- Helpers ----

    private void clearPending() {
        pendingReply = null;
        pendingFor = null;
        pendingCall = null;
        runOnUiThread(() -> showConfirm(false));
    }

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
        String lang = Settings.language(this);
        labelView.setText(Phrases.latest(lang));
        if (m == null) {
            senderView.setVisibility(View.GONE);
            messageView.setText(Phrases.noMessage(lang));
        } else {
            senderView.setVisibility(View.VISIBLE);
            senderView.setText(Phrases.spokenName(m.sender));
            messageView.setText(m.text);
        }
    }

    private void showPaper(String said) {
        labelView.setText(Phrases.paper(Settings.language(this)));
        senderView.setVisibility(View.GONE);
        messageView.setText(said);
    }

    private void showConfirm(boolean visible) {
        int v = visible ? View.VISIBLE : View.GONE;
        sendButton.setVisibility(v);
        cancelButton.setVisibility(v);
        String lang = Settings.language(this);
        if (visible && pendingCall != null) sendButton.setText(Phrases.callYes(lang) + "\n" + Phrases.spokenName(pendingCall));
        else if (visible && pendingReply != null) sendButton.setText(Phrases.sendButton(lang) + "\n\"" + pendingReply + "\"");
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

    // ---- UI: warm colours, big type, one clear action at a time ----

    static final int CREAM = 0xFFFFF7ED, INK = 0xFF1C1917, MUTED = 0xFF78716C, CARD = 0xFFFFFFFF,
            SAFFRON = 0xFFEA580C, SAFFRON_SOFT = 0xFFFFEDD5, RED = 0xFFDC2626, GREEN = 0xFF15803D,
            GREEN_SOFT = 0xFFDCFCE7, BLUE = 0xFF1D4ED8, BLUE_SOFT = 0xFFDBEAFE, LINE = 0xFFE7E5E4;
    static final int[] AVATARS = {0xFFEA580C, 0xFF0D9488, 0xFF7C3AED, 0xFFDB2777, 0xFF2563EB, 0xFFCA8A04};

    private TextView labelView, senderView;
    private LinearLayout setupBox;

    private View buildUi() {
        String lang = Settings.language(this);
        getWindow().getDecorView().setBackgroundColor(CREAM);
        getWindow().setStatusBarColor(CREAM);
        getWindow().setNavigationBarColor(CREAM);
        if (getWindow().getInsetsController() != null) {
            int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            getWindow().getInsetsController().setSystemBarsAppearance(light, light);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(12), dp(18), dp(28));

        // Header: name and today's date in the elder's language.
        TextView title = text("🙏 ApnaCall", 30, SAFFRON);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        TextView date = text(today(lang), 18, MUTED);
        root.addView(date, spaced(0, 2, 0, 14));

        // The latest family message, or the photo being read.
        LinearLayout card = card(CARD);
        labelView = text(Phrases.latest(lang), 16, SAFFRON);
        labelView.setTypeface(Typeface.DEFAULT_BOLD);
        senderView = text("", 24, INK);
        senderView.setTypeface(Typeface.DEFAULT_BOLD);
        messageView = text("", 24, INK);
        messageView.setLineSpacing(dp(4), 1f);
        card.addView(labelView);
        card.addView(senderView, spaced(0, 6, 0, 2));
        card.addView(messageView);
        root.addView(card, spaced(0, 0, 0, 16));

        // The one big button.
        talkButton = pill(Phrases.talk(lang), SAFFRON, Color.WHITE, 30, 128, v -> onTalk());
        root.addView(talkButton, spaced(0, 0, 0, 10));

        statusView = text(Phrases.tapToTalk(lang), 20, INK);
        statusView.setGravity(Gravity.CENTER);
        statusView.setPadding(dp(16), dp(12), dp(16), dp(12));
        statusView.setBackground(round(SAFFRON_SOFT, 18, 0));
        root.addView(statusView, spaced(0, 0, 0, 12));

        // Yes / No, shown only while a reply or a call waits for the elder's choice.
        sendButton = pill(Phrases.sendButton(lang), GREEN, Color.WHITE, 26, 100, v -> onSend());
        cancelButton = pill(Phrases.cancelButton(lang), CARD, RED, 24, 84, v -> onCancel());
        cancelButton.setBackground(ripple(round(CARD, 28, RED)));
        root.addView(sendButton, spaced(0, 0, 0, 10));
        root.addView(cancelButton, spaced(0, 0, 0, 12));
        showConfirm(false);

        // Read a paper: camera or a photo already on the phone.
        LinearLayout photos = new LinearLayout(this);
        photos.setOrientation(LinearLayout.HORIZONTAL);
        Button camera = pill(Phrases.readPaper(lang), BLUE, Color.WHITE, 21, 92, v -> onReadPaper());
        Button pick = pill(Phrases.pickPhoto(lang), BLUE_SOFT, BLUE, 21, 92, v -> onPickPhoto());
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half2.leftMargin = dp(10);
        photos.addView(camera, half);
        photos.addView(pick, half2);
        root.addView(photos, spaced(0, 6, 0, 18));

        // A big row per family member: tap to call.
        java.util.List<String> family = new Family(Settings.familyNames(this)).names();
        if (!family.isEmpty()) {
            TextView head = text(Phrases.callFamily(lang), 20, INK);
            head.setTypeface(Typeface.DEFAULT_BOLD);
            root.addView(head, spaced(4, 0, 0, 8));
            for (int i = 0; i < family.size(); i++) root.addView(familyRow(family.get(i), i, lang), spaced(0, 0, 0, 10));
        }

        // Setup, folded away: it is for the family member who installs the app.
        TextView setupToggle = text("⚙  Setup (for the family member who installs this)", 16, MUTED);
        setupToggle.setPadding(dp(4), dp(18), dp(4), dp(10));
        root.addView(setupToggle);
        setupBox = card(CARD);
        setupToggle.setOnClickListener(v -> setupBox.setVisibility(
                setupBox.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        keyField = field("Sarvam API key", Settings.apiKey(this), true);
        familyField = field("Family names as saved in WhatsApp, comma separated", Settings.familyNames(this), false);
        languagePicker = new Spinner(this);
        ArrayAdapter<String> names = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Phrases.LANGUAGE_NAMES);
        names.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        languagePicker.setAdapter(names);
        languagePicker.setSelection(Math.max(0, java.util.Arrays.asList(Phrases.LANGUAGES).indexOf(lang)));
        setupBox.addView(text("Sarvam API key", 15, MUTED));
        setupBox.addView(keyField);
        setupBox.addView(text("Family names", 15, MUTED), spaced(0, 10, 0, 0));
        setupBox.addView(familyField);
        setupBox.addView(text("Language", 15, MUTED), spaced(0, 10, 0, 0));
        setupBox.addView(languagePicker);
        setupBox.addView(pill("Save", SAFFRON, Color.WHITE, 18, 56, v -> {
            String chosen = Phrases.LANGUAGES[languagePicker.getSelectedItemPosition()];
            boolean changed = !chosen.equals(Settings.language(this))
                    || !familyField.getText().toString().trim().equals(Settings.familyNames(this));
            Settings.save(this, keyField.getText().toString(), familyField.getText().toString(), chosen);
            log("Saved. Family: " + Settings.familyNames(this) + ". Language: " + chosen);
            if (changed) recreate();  // redraw the buttons in the new language and the call buttons
        }), spaced(0, 14, 0, 8));
        setupBox.addView(pill("Turn on notification access", SAFFRON_SOFT, SAFFRON, 16, 52, v ->
                startActivity(new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))), spaced(0, 0, 0, 8));
        setupBox.addView(pill("Test voice", SAFFRON_SOFT, SAFFRON, 16, 52,
                v -> work.execute(() -> say(Phrases.hello(Settings.language(this))))), spaced(0, 0, 0, 8));
        logView = text("", 12, MUTED);
        logView.setTypeface(Typeface.MONOSPACE);
        setupBox.addView(logView);
        setupBox.setVisibility(Settings.apiKey(this).isEmpty() ? View.VISIBLE : View.GONE);
        root.addView(setupBox);

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.addView(root);
        // Android 15+ draws behind the status and navigation bars: keep the content clear of them.
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return android.view.WindowInsets.CONSUMED;
        });
        return scroll;
    }

    /** A family member: a coloured circle with their initial, their name, and a green call button. */
    private View familyRow(String name, int index, String lang) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        row.setBackground(ripple(round(CARD, 22, LINE)));
        row.setMinimumHeight(dp(84));
        row.setOnClickListener(v -> startCall(name));
        row.setContentDescription(Phrases.callButton(lang, name));

        String shown = Phrases.spokenName(name);
        TextView avatar = text(shown.isEmpty() ? "?" : shown.substring(0, shown.offsetByCodePoints(0, 1)).toUpperCase(), 26, Color.WHITE);
        avatar.setTypeface(Typeface.DEFAULT_BOLD);
        avatar.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(AVATARS[index % AVATARS.length]);
        avatar.setBackground(circle);
        row.addView(avatar, new LinearLayout.LayoutParams(dp(56), dp(56)));

        TextView label = text(shown, 24, INK);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setPadding(dp(14), 0, dp(8), 0);
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView call = text("📞", 26, GREEN);
        call.setGravity(Gravity.CENTER);
        GradientDrawable green = new GradientDrawable();
        green.setShape(GradientDrawable.OVAL);
        green.setColor(GREEN_SOFT);
        call.setBackground(green);
        row.addView(call, new LinearLayout.LayoutParams(dp(60), dp(60)));
        return row;
    }

    private String today(String lang) {
        String code = Phrases.code(lang);
        java.util.Locale locale = new java.util.Locale(code.equals("od") ? "or" : code, "IN");
        return java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL, locale).format(new java.util.Date());
    }

    private LinearLayout card(int color) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(20), dp(18), dp(20), dp(20));
        c.setBackground(round(color, 24, LINE));
        c.setElevation(dp(2));
        return c;
    }

    private GradientDrawable round(int color, int radiusDp, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        if (stroke != 0) d.setStroke(dp(2), stroke);
        return d;
    }

    private RippleDrawable ripple(GradientDrawable shape) {
        return new RippleDrawable(ColorStateList.valueOf(0x33000000), shape, null);
    }

    private Button pill(String label, int bg, int fg, int sp, int minHeightDp, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(sp);
        b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(minHeightDp));
        b.setMinimumHeight(dp(minHeightDp));
        b.setPadding(dp(16), dp(12), dp(16), dp(12));
        b.setStateListAnimator(null);
        b.setBackground(ripple(round(bg, 28, 0)));
        b.setElevation(bg == CARD || bg == SAFFRON_SOFT || bg == BLUE_SOFT ? 0 : dp(3));
        b.setOnClickListener(l);
        return b;
    }

    private void paintTalk(boolean recording) {
        String lang = Settings.language(this);
        talkButton.setText(recording ? Phrases.stop(lang) : Phrases.talk(lang));
        talkButton.setBackground(ripple(round(recording ? RED : SAFFRON, 28, 0)));
    }

    private LinearLayout.LayoutParams spaced(int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private EditText field(String hint, String value, boolean secret) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        e.setTextColor(INK);
        if (secret) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
