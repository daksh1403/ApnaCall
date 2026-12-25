package dev.daksh.apnacall;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.io.ByteArrayOutputStream;

/** Records 16 kHz mono speech from the mic, capped at 25 s to stay under Saaras' 30 s limit. */
public final class Recorder {

    public static final int RATE = 16_000;
    private static final int MAX_BYTES = RATE * 2 * 25;

    private volatile boolean recording;
    private Thread thread;
    private final ByteArrayOutputStream pcm = new ByteArrayOutputStream();

    public boolean isRecording() {
        return recording;
    }

    /** Caller must already hold RECORD_AUDIO. */
    @SuppressWarnings("MissingPermission")
    public void start() {
        pcm.reset();
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 8192));
        recording = true;
        thread = new Thread(() -> {
            byte[] buf = new byte[4096];
            rec.startRecording();
            while (recording && pcm.size() < MAX_BYTES) {
                int n = rec.read(buf, 0, buf.length);
                if (n > 0) pcm.write(buf, 0, n);
            }
            rec.stop();
            rec.release();
            recording = false;
        }, "apnacall-mic");
        thread.start();
    }

    /** Stops and returns the recording as WAV. */
    public byte[] stop() throws InterruptedException {
        recording = false;
        if (thread != null) thread.join(2000);
        return Wav.fromPcm16(pcm.toByteArray(), RATE);
    }
}
