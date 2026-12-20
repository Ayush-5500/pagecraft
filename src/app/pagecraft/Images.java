package app.pagecraft;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.media.ExifInterface;

import app.pagecraft.pdf.ImageIn;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;

/** Loading photos (with their camera rotation), rotating, cropping, JPEG encoding. */
final class Images {
    private Images() {}

    static boolean readable(File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        return o.outWidth > 0 && o.outHeight > 0 || ImageIn.readable(f);
    }

    /** Small preview for file lists, or null if the phone can't read it. */
    static Bitmap thumb(File f, int side) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0 || o.outHeight <= 0) {
            try {
                return own(f, side * 2);
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                return null;
            }
        }
        int sample = 1;
        while (Math.min(o.outWidth, o.outHeight) / (sample * 2) >= side) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        Bitmap b = BitmapFactory.decodeFile(f.getPath(), d);
        if (b == null) return null;
        float longest = Math.max(b.getWidth(), b.getHeight()), shortest = Math.min(b.getWidth(), b.getHeight());
        return rotate(shrink(b, Math.round(Math.max(side, side * longest / shortest))), exifRotation(f));
    }

    /** Decodes a photo, upright, with its longest side at most maxSide pixels. */
    static Bitmap load(File f, int maxSide) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0 || o.outHeight <= 0) {
            Bitmap own = own(f, maxSide);
            if (own == null) throw new IOException("Couldn't read one of the photos. It may be a type this phone can't open.");
            return own;
        }
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        Bitmap b = BitmapFactory.decodeFile(f.getPath(), d);
        if (b == null) throw new IOException("Couldn't read one of the photos. It may be a type this phone can't open.");
        return rotate(shrink(b, maxSide), exifRotation(f));
    }

    private static Bitmap shrink(Bitmap b, int maxSide) {
        int longest = Math.max(b.getWidth(), b.getHeight());
        if (longest <= maxSide) return b;
        float s = maxSide / (float) longest;
        Bitmap scaled = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * s)), Math.max(1, Math.round(b.getHeight() * s)), true);
        if (scaled != b) b.recycle();
        return scaled;
    }

    /** TIFF, TGA, QOI and PNM, which the phone itself can't open; null for anything else. */
    private static Bitmap own(File f, int maxSide) throws IOException {
        ImageIn.Image img = ImageIn.read(f, maxSide, Images::jpegPixels);
        if (img == null) return null;
        Bitmap b = Bitmap.createBitmap(img.px, img.w, img.h, Bitmap.Config.ARGB_8888);
        img.px = null;
        b.setHasAlpha(img.alpha);
        // the turn comes from our reader alone; asking ExifInterface too could apply it twice
        return rotate(shrink(b, maxSide), img.rotation);
    }

    private static int[] jpegPixels(byte[] data, int[] size) throws IOException {
        Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (b == null) throw new IOException("This picture is damaged or uses a form Pagecraft can't read");
        size[0] = b.getWidth();
        size[1] = b.getHeight();
        int[] px = new int[size[0] * size[1]];
        b.getPixels(px, 0, size[0], 0, 0, size[0], size[1]);
        b.recycle();
        return px;
    }

    static int exifRotation(File f) {
        try {
            int o = new ExifInterface(f.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            switch (o) {
                case ExifInterface.ORIENTATION_ROTATE_90: case ExifInterface.ORIENTATION_TRANSPOSE: return 90;
                case ExifInterface.ORIENTATION_ROTATE_180: case ExifInterface.ORIENTATION_FLIP_VERTICAL: return 180;
                case ExifInterface.ORIENTATION_ROTATE_270: case ExifInterface.ORIENTATION_TRANSVERSE: return 270;
                default: return 0;
            }
        } catch (IOException | RuntimeException e) {
            return 0; // no EXIF (PNG, WebP...) is normal
        }
    }

    static Bitmap rotate(Bitmap b, int deg) {
        deg = ((deg % 360) + 360) % 360;
        if (deg == 0) return b;
        Matrix m = new Matrix();
        m.postRotate(deg);
        Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        if (r != b) b.recycle();
        return r;
    }

    /** Applies the user's rotation, then the crop (fractions of the rotated photo). */
    static Bitmap transform(Bitmap b, int rotation, float[] crop) {
        b = rotate(b, rotation);
        if (crop == null) return b;
        int w = b.getWidth(), h = b.getHeight();
        int l = clamp(Math.round(crop[0] * w), 0, w - 1), t = clamp(Math.round(crop[1] * h), 0, h - 1);
        int r = clamp(Math.round(crop[2] * w), l + 1, w), bt = clamp(Math.round(crop[3] * h), t + 1, h);
        if (l == 0 && t == 0 && r == w && bt == h) return b;
        Bitmap c = Bitmap.createBitmap(b, l, t, r - l, bt - t);
        if (c != b) b.recycle();
        return c;
    }

    /** Rotates a crop rectangle together with the photo, 90 degrees clockwise. */
    static float[] rotateCrop(float[] c) {
        if (c == null) return null;
        return new float[]{1 - c[3], c[0], 1 - c[1], c[2]};
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    /** JPEG bytes; transparent areas become white instead of black. */
    static byte[] jpeg(Bitmap b, int quality) {
        Bitmap src = b;
        if (b.hasAlpha()) {
            src = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
            src.eraseColor(Color.WHITE);
            new Canvas(src).drawBitmap(b, 0, 0, null);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(4096, b.getWidth() * b.getHeight() / 4));
        src.compress(Bitmap.CompressFormat.JPEG, quality, out);
        if (src != b) src.recycle();
        return out.toByteArray();
    }

    static Bitmap cleanScan(Bitmap b) {
        if (!b.isMutable()) {
            Bitmap m = b.copy(Bitmap.Config.ARGB_8888, true);
            b.recycle();
            b = m;
        }
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        app.pagecraft.pdf.Tools.cleanScan(px, w, h);
        b.setPixels(px, 0, w, 0, 0, w, h);
        return b;
    }
}
