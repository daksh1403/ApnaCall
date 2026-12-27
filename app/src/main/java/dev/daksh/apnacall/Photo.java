package dev.daksh.apnacall;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Turns a photo (from the camera, the gallery or a WhatsApp share) into a JPEG small enough to
 * upload quickly on a slow connection but sharp enough to read: the long side at most 2000 px,
 * turned upright.
 */
final class Photo {

    static final int MAX_SIDE = 2000;

    private Photo() {}

    static byte[] jpeg(Context c, Uri uri) throws IOException {
        BitmapFactory.Options size = new BitmapFactory.Options();
        size.inJustDecodeBounds = true;
        try (InputStream in = open(c, uri)) {
            BitmapFactory.decodeStream(in, null, size);
        }
        if (size.outWidth <= 0 || size.outHeight <= 0) throw new IOException("Not a photo");

        BitmapFactory.Options read = new BitmapFactory.Options();
        read.inSampleSize = sampleSize(size.outWidth, size.outHeight);
        Bitmap bitmap;
        try (InputStream in = open(c, uri)) {
            bitmap = BitmapFactory.decodeStream(in, null, read);
        }
        if (bitmap == null) throw new IOException("Could not open the photo");

        int degrees = 0;
        try (InputStream in = open(c, uri)) {
            switch (new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                case ExifInterface.ORIENTATION_ROTATE_90 -> degrees = 90;
                case ExifInterface.ORIENTATION_ROTATE_180 -> degrees = 180;
                case ExifInterface.ORIENTATION_ROTATE_270 -> degrees = 270;
                default -> degrees = 0;
            }
        } catch (IOException | RuntimeException ignored) {
            // No orientation data: keep the photo as it is.
        }
        float scale = Math.min(1f, (float) MAX_SIDE / Math.max(bitmap.getWidth(), bitmap.getHeight()));
        if (degrees != 0 || scale < 1f) {
            Matrix m = new Matrix();
            m.postScale(scale, scale);
            m.postRotate(degrees);
            Bitmap turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), m, true);
            if (turned != bitmap) bitmap.recycle();
            bitmap = turned;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out);
        bitmap.recycle();
        return out.toByteArray();
    }

    /** The largest power of two that keeps the long side at or above {@link #MAX_SIDE}. */
    static int sampleSize(int width, int height) {
        int sample = 1;
        while (Math.max(width, height) / (sample * 2) >= MAX_SIDE) sample *= 2;
        return sample;
    }

    private static InputStream open(Context c, Uri uri) throws IOException {
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("Could not open the photo");
        return in;
    }
}
