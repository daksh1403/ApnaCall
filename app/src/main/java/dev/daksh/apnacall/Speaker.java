package dev.daksh.apnacall;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/** Plays Bulbul's WAV audio through the phone speaker. */
public final class Speaker {

    private final Context context;
    private volatile MediaPlayer player;
    private Object playing;  // lock of the clip now playing, so stop() can wake playAndWait

    public Speaker(Context context) {
        this.context = context.getApplicationContext();
    }

    /** Plays the clip and blocks until it finishes, so steps happen one after another. */
    public void playAndWait(byte[] wav) throws IOException, InterruptedException {
        File f = new File(context.getCacheDir(), "speech.wav");
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(wav);
        }
        Object done = new Object();
        synchronized (done) {
            release();
            synchronized (this) { playing = done; }
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            player.setDataSource(f.getAbsolutePath());
            player.setOnCompletionListener(mp -> { synchronized (done) { done.notifyAll(); } });
            player.prepare();
            player.start();
            done.wait(60_000);
        }
        synchronized (this) {
            if (playing == done) playing = null;
        }
        release();
        f.delete();
    }

    /**
     * Stops whatever is being said, at once. Called when the elder taps Talk, so the microphone
     * never records the app's own voice.
     */
    public void stop() {
        MediaPlayer p;
        Object done;
        synchronized (this) {  // take both, then let go before waking the player thread
            p = player;
            done = playing;
        }
        if (p != null) {
            try {
                p.stop();
            } catch (IllegalStateException ignored) {
                // not started yet or already finished
            }
        }
        if (done != null) {
            synchronized (done) { done.notifyAll(); }
        }
    }

    public synchronized void release() {
        if (player != null) {
            player.release();
            player = null;
        }
    }
}
