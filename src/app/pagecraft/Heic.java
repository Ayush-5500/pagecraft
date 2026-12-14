package app.pagecraft;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Build;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Saves a photo as HEIC with the phone's own HEVC encoder, as a grid of 512-pixel tiles. */
final class Heic {
    private Heic() {}

    private static final String HEVC = "video/hevc";
    private static final int TILE = 512; // every HEVC encoder manages this size; some manage nothing bigger

    static boolean supported() { return Build.VERSION.SDK_INT >= 28 && encoder() != null; }

    private static MediaCodecInfo encoder() {
        for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (!i.isEncoder()) continue;
            for (String t : i.getSupportedTypes()) {
                if (t.equalsIgnoreCase(HEVC) && i.getCapabilitiesForType(t).getVideoCapabilities().isSizeSupported(TILE, TILE)) return i;
            }
        }
        return null;
    }

    /** b must have no transparency. */
    @TargetApi(28)
    static void write(Bitmap b, File out) throws IOException {
        MediaCodecInfo chosen = encoder();
        if (chosen == null) throw new IOException("This phone can't make HEIC files");
        int w = b.getWidth(), h = b.getHeight(), cols = (w + TILE - 1) / TILE, rows = (h + TILE - 1) / TILE, tiles = cols * rows;

        MediaCodecInfo.CodecCapabilities caps = chosen.getCapabilitiesForType(HEVC);
        MediaFormat in = MediaFormat.createVideoFormat(HEVC, TILE, TILE);
        in.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        in.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        in.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 0); // every tile stands alone
        in.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC);
        in.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
        in.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
        in.setInteger(MediaFormat.KEY_BIT_RATE, caps.getVideoCapabilities().getBitrateRange().clamp(15_000_000));
        MediaCodecInfo.EncoderCapabilities enc = caps.getEncoderCapabilities();
        if (enc.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ)) {
            in.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ);
            int lo = enc.getQualityRange().getLower(), hi = enc.getQualityRange().getUpper();
            in.setInteger(MediaFormat.KEY_QUALITY, lo + (hi - lo) * 9 / 10);
        }

        MediaCodec codec = MediaCodec.createByCodecName(chosen.getName());
        MediaMuxer mux = null;
        try {
            codec.configure(in, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_HEIF);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int[] px = new int[TILE * TILE];
            int fed = 0, written = 0, track = -1;
            long progress = System.currentTimeMillis();
            while (true) {
                if (fed <= tiles) {
                    int i = codec.dequeueInputBuffer(10_000);
                    if (i >= 0) {
                        if (fed < tiles) {
                            fill(codec.getInputImage(i), b, fed % cols, fed / cols, px);
                            codec.queueInputBuffer(i, 0, TILE * TILE * 3 / 2, fed * 33_333L, 0);
                        } else {
                            codec.queueInputBuffer(i, 0, 0, fed * 33_333L, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        }
                        fed++;
                        progress = System.currentTimeMillis();
                    }
                }
                int o = codec.dequeueOutputBuffer(info, 10_000);
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = mux.addTrack(picture(codec.getOutputFormat(), w, h, rows, cols));
                    mux.start();
                } else if (o >= 0) {
                    boolean end = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                        if (track < 0) throw new IOException("The encoder gave no format");
                        info.flags |= MediaCodec.BUFFER_FLAG_KEY_FRAME;
                        ByteBuffer data = codec.getOutputBuffer(o);
                        mux.writeSampleData(track, data, info);
                        written++;
                    }
                    codec.releaseOutputBuffer(o, false);
                    progress = System.currentTimeMillis();
                    if (end) break;
                }
                if (System.currentTimeMillis() - progress > 20_000) throw new IOException("The encoder stopped responding");
            }
            if (written != tiles) throw new IOException("The encoder lost part of the picture");
            mux.stop();
        } finally {
            codec.release();
            if (mux != null) {
                try { mux.release(); } catch (RuntimeException ignored) { } // don't hide the first error
            }
        }
    }

    private static MediaFormat picture(MediaFormat encoded, int w, int h, int rows, int cols) {
        MediaFormat f = new MediaFormat();
        f.setString(MediaFormat.KEY_MIME, "image/vnd.android.heic");
        f.setInteger(MediaFormat.KEY_WIDTH, w);
        f.setInteger(MediaFormat.KEY_HEIGHT, h);
        f.setByteBuffer("csd-0", encoded.getByteBuffer("csd-0"));
        f.setInteger(MediaFormat.KEY_IS_DEFAULT, 1);
        f.setInteger("tile-width", TILE);
        f.setInteger("tile-height", TILE);
        f.setInteger("grid-rows", rows);
        f.setInteger("grid-cols", cols);
        return f;
    }

    /** One tile as YUV (BT.601, limited range); past the photo's edge the last pixel is repeated. */
    private static void fill(Image img, Bitmap b, int col, int row, int[] px) {
        int w = Math.min(TILE, b.getWidth() - col * TILE), h = Math.min(TILE, b.getHeight() - row * TILE);
        b.getPixels(px, 0, TILE, col * TILE, row * TILE, w, h);
        for (int y = 0; y < h; y++) for (int x = w; x < TILE; x++) px[y * TILE + x] = px[y * TILE + w - 1];
        for (int y = h; y < TILE; y++) System.arraycopy(px, (h - 1) * TILE, px, y * TILE, TILE);

        Image.Plane[] p = img.getPlanes();
        ByteBuffer ys = p[0].getBuffer(), us = p[1].getBuffer(), vs = p[2].getBuffer();
        for (int y = 0; y < TILE; y++) {
            for (int x = 0; x < TILE; x++) {
                int c = px[y * TILE + x], r = c >> 16 & 255, g = c >> 8 & 255, bl = c & 255;
                ys.put(y * p[0].getRowStride() + x * p[0].getPixelStride(), (byte) (((66 * r + 129 * g + 25 * bl + 128) >> 8) + 16));
            }
        }
        for (int y = 0; y < TILE / 2; y++) {
            for (int x = 0; x < TILE / 2; x++) {
                int r = 0, g = 0, bl = 0;
                for (int k = 0; k < 4; k++) {
                    int c = px[(y * 2 + k / 2) * TILE + x * 2 + k % 2];
                    r += c >> 16 & 255;
                    g += c >> 8 & 255;
                    bl += c & 255;
                }
                r /= 4;
                g /= 4;
                bl /= 4;
                us.put(y * p[1].getRowStride() + x * p[1].getPixelStride(), (byte) (((-38 * r - 74 * g + 112 * bl + 128) >> 8) + 128));
                vs.put(y * p[2].getRowStride() + x * p[2].getPixelStride(), (byte) (((112 * r - 94 * g - 18 * bl + 128) >> 8) + 128));
            }
        }
    }
}
