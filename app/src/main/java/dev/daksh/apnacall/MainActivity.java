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
import android.widget.ImageView;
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
    private EditText keyField, familyField;
    private Spinner languagePicker;

    private static final int ASK_MIC = 1, ASK_CONTACTS = 2;

    /** A reply or a call waiting for the elder's yes. Only one at a time. */
    private volatile String pendingReply;
    private volatile FamilyMessage pendingFor;
    private volatile String pendingCall;
    private volatile String pendingShare;
    private volatile String paperSaid;
    /** A call to start once the contacts permission is granted. */
    private volatile String callAfterPermission;
    /** What was last read out (a message or a paper), kept so "say it again" is instant and free. */
    private volatile byte[] lastWords;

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
        if (pendingShare != null) clearPending();  // a new message replaces the offer to send a paper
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
            lastWords = wav;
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
        String share = pendingShare;
        String said = paperSaid;
        clearPending();
        if (call != null) {
            startCall(call);
            return;
        }
        if (share != null) {
            sharePaper(share, said);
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
                java.nio.file.Files.write(PhotoProvider.file(this).toPath(), jpeg);  // kept to send to family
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
                status(said);
                byte[] wav = sarvam.speak(said, lang);
                lastWords = wav;
                speaker.playAndWait(wav);
                offerShare(said, lang);
            } catch (Exception e) {
                fail(e);
            }
        });
    }

    /** After a paper is read, offers to send its photo to a family member. Nothing goes without a yes. */
    private void offerShare(String said, String lang) {
        String name = Share.to(new Family(Settings.familyNames(this)), MessageStore.latest());
        if (name == null || pendingReply != null || pendingCall != null) {
            status(Phrases.tapToTalk(lang));
            return;
        }
        pendingShare = name;
        paperSaid = said;
        runOnUiThread(() -> showConfirm(true));
        say(Phrases.askShare(lang, name));
    }

    /** Opens the family member's WhatsApp chat with the photo and what was read out; they tap send. */
    private void sharePaper(String name, String said) {
        String lang = Settings.language(this);
        speaker.stop();
        work.execute(() -> {
            Intent send = Share.paper(this, name, said);
            if (send == null) {
                say(Phrases.cannotReply(lang));
                return;
            }
            say(Phrases.sharing(lang, name));
            runOnUiThread(() -> {
                try {
                    startActivity(send);
                    log("Opened WhatsApp to send the paper to " + name);
                } catch (android.content.ActivityNotFoundException e) {
                    fail(e);
                }
            });
        });
    }

    // ---- Say it again: a tap on the card repeats what was last read out ----

    private void onReplay() {
        if (recorder.isRecording()) return;
        speaker.stop();
        byte[] words = lastWords;
        FamilyMessage latest = MessageStore.latest();
        String lang = Settings.language(this);
        work.execute(() -> {
            try {
                if (words != null) {
                    log("Saying it again (no new request)");
                    status(Phrases.speaking(lang));
                    speaker.playAndWait(words);
                    status(Phrases.tapToTalk(lang));
                } else if (latest != null) {
                    readAloud(latest);
                }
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
        pendingShare = null;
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
        android.util.Log.w("ApnaCall", "Failed", e);
        log("Error: " + e.getMessage());
        status("Something went wrong. Please try again.");
    }

    private void showLatest(FamilyMessage m) {
        String lang = Settings.language(this);
        labelView.setText(Phrases.latest(lang));
        labelIcon.setImageDrawable(tinted(R.drawable.ic_chat, PRIMARY));
        labelView.setTextColor(PRIMARY);
        if (m == null) {
            senderView.setVisibility(View.GONE);
            messageView.setText(Phrases.noMessage(lang));
        } else {
            senderView.setVisibility(View.VISIBLE);
            senderView.setText(Phrases.spokenName(m.sender));
            messageView.setText(m.text);
        }
    }

    private android.graphics.drawable.Drawable tinted(int res, int color) {
        android.graphics.drawable.Drawable d = getDrawable(res).mutate();
        d.setTint(color);
        return d;
    }

    private void showPaper(String said) {
        labelView.setText(Phrases.paper(Settings.language(this)));
        labelIcon.setImageDrawable(tinted(R.drawable.ic_doc, INDIGO));
        labelView.setTextColor(INDIGO);
        senderView.setVisibility(View.GONE);
        messageView.setText(said);
    }

    private void showConfirm(boolean visible) {
        confirmRow.setVisibility(visible ? View.VISIBLE : View.GONE);
        String lang = Settings.language(this);
        if (visible && pendingCall != null) sendTile.setText(Phrases.callYes(lang));
        else if (visible) sendTile.setText(Phrases.sendButton(lang));
    }

    private void status(String s) {
        runOnUiThread(() -> statusView.setText(s));
    }

    private void log(String line) {
        android.util.Log.i("ApnaCall", line);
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

    // ---- UI: calm colours, big type, drawn icons, one clear action at a time ----

    static final int BG = 0xFFF8F5F0, INK = 0xFF1F2328, MUTED = 0xFF6B6560, CARD = 0xFFFFFFFF, LINE = 0xFFE9E4DC,
            PRIMARY = 0xFFC2410C, PRIMARY_SOFT = 0xFFFDEBDD, RED = 0xFFB91C1C, RED_SOFT = 0xFFFDE8E8,
            GREEN = 0xFF15803D, GREEN_SOFT = 0xFFE3F5E9, TEAL = 0xFF0F766E, TEAL_SOFT = 0xFFDDF3F0,
            INDIGO = 0xFF3730A3, INDIGO_SOFT = 0xFFE6E8FB;
    static final int[] AVATARS = {0xFFC2410C, 0xFF0F766E, 0xFF6D28D9, 0xFFBE185D, 0xFF1D4ED8, 0xFFA16207};

    /** A big tappable block: an icon above or beside a label. */
    static final class Tile {
        final LinearLayout view;
        final ImageView icon;
        final TextView label;

        Tile(LinearLayout view, ImageView icon, TextView label) {
            this.view = view;
            this.icon = icon;
            this.label = label;
        }

        void setText(String s) { label.setText(s); }
        void setVisibility(int v) { view.setVisibility(v); }
    }

    private TextView labelView, senderView;
    private ImageView labelIcon;
    private LinearLayout setupBox, confirmRow;
    private ScrollView scroll;

    private View buildUi() {
        String lang = Settings.language(this);
        getWindow().getDecorView().setBackgroundColor(BG);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        if (getWindow().getInsetsController() != null) {
            int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            getWindow().getInsetsController().setSystemBarsAppearance(light, light);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(16), dp(20), dp(32));

        // Header: name and date on the left, a quiet settings button on the right.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("ApnaCall", 28, INK);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        title.setLetterSpacing(-0.01f);
        names.addView(title);
        names.addView(text(today(lang), 17, MUTED));
        header.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView gear = icon(R.drawable.ic_tune, MUTED, 26);
        gear.setPadding(dp(12), dp(12), dp(12), dp(12));
        gear.setBackground(ripple(oval(CARD, LINE)));
        gear.setContentDescription("Setup");
        gear.setOnClickListener(v -> toggleSetup());
        header.addView(gear, new LinearLayout.LayoutParams(dp(52), dp(52)));
        root.addView(header, spaced(0, 0, 0, 18));

        // The latest family message, or the paper being read.
        LinearLayout card = card();
        LinearLayout labelRow = new LinearLayout(this);
        labelRow.setGravity(Gravity.CENTER_VERTICAL);
        labelIcon = icon(R.drawable.ic_chat, PRIMARY, 18);
        labelRow.addView(labelIcon, new LinearLayout.LayoutParams(dp(18), dp(18)));
        labelView = text(Phrases.latest(lang), 16, PRIMARY);
        labelView.setTypeface(Typeface.DEFAULT_BOLD);
        labelView.setPadding(dp(8), 0, 0, 0);
        labelRow.addView(labelView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView replay = icon(R.drawable.ic_replay, MUTED, 22);
        replay.setContentDescription("Say it again");
        labelRow.addView(replay, new LinearLayout.LayoutParams(dp(22), dp(22)));
        senderView = text("", 22, INK);
        senderView.setTypeface(Typeface.DEFAULT_BOLD);
        messageView = text("", 24, INK);
        messageView.setLineSpacing(dp(5), 1f);
        card.addView(labelRow);
        card.addView(senderView, spaced(0, 10, 0, 2));
        card.addView(messageView, spaced(0, 6, 0, 0));
        card.setOnClickListener(v -> onReplay());
        card.setForeground(new RippleDrawable(ColorStateList.valueOf(0x14000000), null, round(Color.WHITE, 28, 0)));
        root.addView(card, spaced(0, 0, 0, 18));

        // The one big button.
        Tile talk = tile(R.drawable.ic_mic, Phrases.talk(lang), PRIMARY, Color.WHITE, 30, 44, true);
        talk.view.setMinimumHeight(dp(150));
        talk.view.setElevation(dp(4));
        talk.view.setOnClickListener(v -> onTalk());
        talkTile = talk;
        root.addView(talk.view, spaced(0, 0, 0, 10));

        statusView = text(Phrases.tapToTalk(lang), 19, MUTED);
        statusView.setGravity(Gravity.CENTER);
        statusView.setPadding(dp(12), dp(6), dp(12), dp(14));
        root.addView(statusView);

        // Yes / No, side by side, shown only while a reply or a call waits for the elder's choice.
        confirmRow = new LinearLayout(this);
        confirmRow.setOrientation(LinearLayout.HORIZONTAL);
        sendTile = tile(R.drawable.ic_check, Phrases.sendButton(lang), GREEN, Color.WHITE, 22, 36, true);
        sendTile.view.setMinimumHeight(dp(124));
        sendTile.view.setElevation(dp(3));
        sendTile.view.setOnClickListener(v -> onSend());
        cancelTile = tile(R.drawable.ic_close, Phrases.cancelButton(lang), CARD, RED, 22, 36, true);
        cancelTile.view.setMinimumHeight(dp(124));
        cancelTile.view.setBackground(ripple(round(CARD, 28, RED)));
        cancelTile.view.setOnClickListener(v -> onCancel());
        confirmRow.addView(sendTile.view, weighted(0));
        confirmRow.addView(cancelTile.view, weighted(12));
        root.addView(confirmRow, spaced(0, 0, 0, 18));
        showConfirm(false);

        // Read a paper: the camera, or a photo already on the phone.
        LinearLayout photos = new LinearLayout(this);
        photos.setOrientation(LinearLayout.HORIZONTAL);
        Tile camera = tile(R.drawable.ic_camera, Phrases.readPaper(lang), INDIGO, Color.WHITE, 19, 34, true);
        camera.view.setOnClickListener(v -> onReadPaper());
        Tile pick = tile(R.drawable.ic_image, Phrases.pickPhoto(lang), INDIGO_SOFT, INDIGO, 19, 34, true);
        pick.view.setOnClickListener(v -> onPickPhoto());
        for (Tile t : new Tile[]{camera, pick}) t.view.setMinimumHeight(dp(124));
        photos.addView(camera.view, weighted(0));
        photos.addView(pick.view, weighted(12));
        root.addView(photos, spaced(0, 0, 0, 26));

        // A big row per family member: tap to call.
        java.util.List<String> family = new Family(Settings.familyNames(this)).names();
        if (!family.isEmpty()) {
            TextView head = text(Phrases.callFamily(lang), 18, MUTED);
            head.setTypeface(Typeface.DEFAULT_BOLD);
            root.addView(head, spaced(4, 0, 0, 10));
            for (int i = 0; i < family.size(); i++) root.addView(familyRow(family.get(i), i, lang), spaced(0, 0, 0, 12));
        }

        // Setup, folded away: it is for the family member who installs the app.
        TextView setupLink = text("Setup (for the family member who installs this)", 15, MUTED);
        setupLink.setGravity(Gravity.CENTER);
        setupLink.setPadding(dp(8), dp(20), dp(8), dp(12));
        setupLink.setOnClickListener(v -> toggleSetup());
        root.addView(setupLink);
        setupBox = card();
        keyField = field("Sarvam API key", Settings.apiKey(this), true);
        familyField = field("Family names as saved in WhatsApp, comma separated", Settings.familyNames(this), false);
        languagePicker = new Spinner(this);
        ArrayAdapter<String> langs = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Phrases.LANGUAGE_NAMES);
        langs.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        languagePicker.setAdapter(langs);
        languagePicker.setSelection(Math.max(0, java.util.Arrays.asList(Phrases.LANGUAGES).indexOf(lang)));
        setupBox.addView(text("Sarvam API key", 15, MUTED));
        setupBox.addView(keyField);
        setupBox.addView(text("Family names", 15, MUTED), spaced(0, 12, 0, 0));
        setupBox.addView(familyField);
        setupBox.addView(text("Language", 15, MUTED), spaced(0, 12, 0, 0));
        setupBox.addView(languagePicker);
        setupBox.addView(pill("Save", PRIMARY, Color.WHITE, v -> {
            String chosen = Phrases.LANGUAGES[languagePicker.getSelectedItemPosition()];
            boolean changed = !chosen.equals(Settings.language(this))
                    || !familyField.getText().toString().trim().equals(Settings.familyNames(this));
            Settings.save(this, keyField.getText().toString(), familyField.getText().toString(), chosen);
            log("Saved. Family: " + Settings.familyNames(this) + ". Language: " + chosen);
            if (changed) recreate();  // redraw the buttons in the new language and the call buttons
        }), spaced(0, 16, 0, 8));
        setupBox.addView(pill("Turn on notification access", PRIMARY_SOFT, PRIMARY, v ->
                startActivity(new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))), spaced(0, 0, 0, 8));
        setupBox.addView(pill("Test voice", PRIMARY_SOFT, PRIMARY,
                v -> work.execute(() -> say(Phrases.hello(Settings.language(this))))), spaced(0, 0, 0, 10));
        logView = text("", 12, MUTED);
        logView.setTypeface(Typeface.MONOSPACE);
        setupBox.addView(logView);
        setupBox.setVisibility(Settings.apiKey(this).isEmpty() ? View.VISIBLE : View.GONE);
        root.addView(setupBox);

        scroll = new ScrollView(this);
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

    private Tile talkTile, sendTile, cancelTile;

    private void toggleSetup() {
        boolean open = setupBox.getVisibility() != View.VISIBLE;
        setupBox.setVisibility(open ? View.VISIBLE : View.GONE);
        if (open) scroll.post(() -> scroll.smoothScrollTo(0, setupBox.getTop()));
    }

    /** A family member: a coloured circle with their initials, their name, and a call button. */
    private View familyRow(String name, int index, String lang) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(14), dp(14), dp(14));
        row.setBackground(ripple(round(CARD, 24, LINE)));
        row.setMinimumHeight(dp(88));
        row.setOnClickListener(v -> startCall(name));
        row.setContentDescription(Phrases.callButton(lang, name));

        String shown = Phrases.spokenName(name);
        TextView avatar = text(initials(shown), 22, Color.WHITE);
        avatar.setTypeface(Typeface.DEFAULT_BOLD);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(oval(AVATARS[index % AVATARS.length], 0));
        row.addView(avatar, new LinearLayout.LayoutParams(dp(56), dp(56)));

        TextView label = text(shown, 23, INK);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setPadding(dp(16), 0, dp(8), 0);
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView call = icon(R.drawable.ic_call, Color.WHITE, 28);
        call.setPadding(dp(15), dp(15), dp(15), dp(15));
        call.setBackground(oval(TEAL, 0));
        row.addView(call, new LinearLayout.LayoutParams(dp(60), dp(60)));
        return row;
    }

    static String initials(String name) {
        String[] parts = name.trim().split("\\s+");
        if (parts.length == 0 || parts[0].isEmpty()) return "?";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(2, parts.length); i++) {
            b.append(parts[i], 0, parts[i].offsetByCodePoints(0, 1));
        }
        return b.toString().toUpperCase();
    }

    private String today(String lang) {
        String code = Phrases.code(lang);
        java.util.Locale locale = new java.util.Locale(code.equals("od") ? "or" : code, "IN");
        return java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL, locale).format(new java.util.Date());
    }

    private Tile tile(int iconRes, String label, int bg, int fg, int sp, int iconDp, boolean vertical) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(14), dp(16), dp(14), dp(16));
        box.setBackground(ripple(round(bg, 28, 0)));
        box.setClickable(true);
        box.setFocusable(true);
        ImageView i = icon(iconRes, fg, iconDp);
        box.addView(i, new LinearLayout.LayoutParams(dp(iconDp), dp(iconDp)));
        TextView t = text(label, sp, fg);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(8), 0, 0);
        box.addView(t);
        box.setContentDescription(label);
        return new Tile(box, i, t);
    }

    private ImageView icon(int res, int tint, int sizeDp) {
        ImageView v = new ImageView(this);
        android.graphics.drawable.Drawable d = getDrawable(res).mutate();
        d.setTint(tint);
        v.setImageDrawable(d);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return v;
    }

    private void tintTile(Tile t, int iconRes, int bg, int fg) {
        android.graphics.drawable.Drawable d = getDrawable(iconRes).mutate();
        d.setTint(fg);
        t.icon.setImageDrawable(d);
        t.label.setTextColor(fg);
        t.view.setBackground(ripple(round(bg, 28, 0)));
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(20), dp(18), dp(20), dp(22));
        c.setBackground(round(CARD, 28, LINE));
        return c;
    }

    private GradientDrawable round(int color, int radiusDp, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        if (stroke != 0) d.setStroke(dp(stroke == LINE ? 1 : 2), stroke);
        return d;
    }

    private GradientDrawable oval(int color, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private RippleDrawable ripple(GradientDrawable shape) {
        return new RippleDrawable(ColorStateList.valueOf(0x26000000), shape, null);
    }

    private Button pill(String label, int bg, int fg, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(17);
        b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinHeight(dp(54));
        b.setMinimumHeight(dp(54));
        b.setStateListAnimator(null);
        b.setBackground(ripple(round(bg, 27, 0)));
        b.setOnClickListener(l);
        return b;
    }

    private void paintTalk(boolean recording) {
        String lang = Settings.language(this);
        talkTile.setText(recording ? Phrases.stop(lang) : Phrases.talk(lang));
        tintTile(talkTile, recording ? R.drawable.ic_stop : R.drawable.ic_mic, recording ? RED : PRIMARY, Color.WHITE);
    }

    private LinearLayout.LayoutParams weighted(int leftMarginDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        p.leftMargin = dp(leftMarginDp);
        return p;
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
