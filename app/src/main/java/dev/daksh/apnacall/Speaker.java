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
    private MediaPlayer player;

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
        release();
        f.delete();
    }

    public void release() {
        if (player != null) {
            player.release();
            player = null;
        }
    }
}
