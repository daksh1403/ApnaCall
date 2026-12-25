package dev.daksh.apnacall;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Wraps raw 16-bit mono PCM in a WAV header, the format Saaras accepts best (16 kHz). */
public final class Wav {

    private Wav() {}

    public static byte[] fromPcm16(byte[] pcm, int sampleRate) {
        int channels = 1, bits = 16;
        int byteRate = sampleRate * channels * bits / 8;
        ByteBuffer b = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + pcm.length).put("WAVE".getBytes());
        b.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) channels)
                .putInt(sampleRate).putInt(byteRate).putShort((short) (channels * bits / 8)).putShort((short) bits);
        b.put("data".getBytes()).putInt(pcm.length).put(pcm);
        return b.array();
    }

    /** Seconds of audio in a PCM16 mono buffer. */
    public static double seconds(byte[] pcm, int sampleRate) {
        return pcm.length / 2.0 / sampleRate;
    }
}
