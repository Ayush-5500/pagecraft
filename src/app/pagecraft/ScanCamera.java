package app.pagecraft;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;

import java.nio.ByteBuffer;
import java.util.Arrays;

/** The back camera: a live picture and quick sharp photos. Used by the Scan screen only, and off whenever that is not showing. */
final class ScanCamera {
    interface Events {
        /** A finished photo, on a background thread. */
        void photo(byte[] jpeg);
        /** On the main thread. */
        void problem(String say);
        void ready(boolean hasLight);
    }

    private static final long MAX_PIXELS = 13_000_000; // enough for print at 300 dots an inch; bigger only slows a long book down

    private final Context c;
    private final TextureView texture;
    private final Events events;
    private HandlerThread thread;
    private Handler back;
    private CameraDevice device;
    private CameraCaptureSession session;
    private ImageReader photos;
    private CaptureRequest.Builder live;
    private Surface preview;
    private int turn, af;
    private boolean light;
    private volatile boolean want;
    private volatile long wantedAt;
    private volatile int generation; // answers for a camera that was closed meanwhile are ignored

    ScanCamera(Context c, TextureView texture, Events events) {
        this.c = c;
        this.texture = texture;
        this.events = events;
    }

    /** Main thread, with the texture ready and the permission given. */
    @SuppressLint("MissingPermission")
    void open() {
        if (thread != null) return;
        SurfaceTexture st = texture.getSurfaceTexture();
        if (st == null) return;
        int gen = ++generation;
        thread = new HandlerThread("camera");
        thread.start();
        back = new Handler(thread.getLooper());
        try {
            CameraManager m = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
            String id = null;
            for (String s : m.getCameraIdList()) {
                Integer f = m.getCameraCharacteristics(s).get(CameraCharacteristics.LENS_FACING);
                if (id == null || f != null && f == CameraCharacteristics.LENS_FACING_BACK) id = s;
                if (f != null && f == CameraCharacteristics.LENS_FACING_BACK) break; // the first one is the main lens
            }
            if (id == null) { fail(gen, "This phone has no camera. Use \"Add photos\" instead."); return; }
            CameraCharacteristics ch = m.getCameraCharacteristics(id);
            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Integer t = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
            turn = t == null ? 90 : t;
            int[] modes = ch.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
            af = CaptureRequest.CONTROL_AF_MODE_OFF;
            if (modes != null) for (int k : modes) if (k == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) af = k;
            boolean hasLight = Boolean.TRUE.equals(ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE));
            Size seen = best(map.getOutputSizes(SurfaceTexture.class), 1600L * 1200), taken = best(map.getOutputSizes(ImageFormat.JPEG), MAX_PIXELS);
            st.setDefaultBufferSize(seen.getWidth(), seen.getHeight());
            preview = new Surface(st);
            photos = ImageReader.newInstance(taken.getWidth(), taken.getHeight(), ImageFormat.JPEG, 3);
            photos.setOnImageAvailableListener(r -> {
                byte[] d;
                try (Image i = r.acquireNextImage()) {
                    if (i == null) return;
                    ByteBuffer b = i.getPlanes()[0].getBuffer();
                    d = new byte[b.remaining()];
                    b.get(d);
                } catch (IllegalStateException e) { // closed at this very moment
                    return;
                }
                events.photo(d);
            }, back);
            m.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) {
                    if (gen != generation) { d.close(); return; }
                    device = d;
                    begin(gen, hasLight);
                }
                @Override public void onDisconnected(CameraDevice d) { d.close(); fail(gen, "Another app took the camera. Close it, then come back here."); }
                @Override public void onError(CameraDevice d, int code) { d.close(); fail(gen, "The camera didn't start. Close other camera apps and try again."); }
            }, back);
        } catch (CameraAccessException | RuntimeException e) {
            fail(gen, "The camera didn't start. Close other camera apps and try again.");
        }
    }

    /** The biggest size no larger than max in the 4:3 shape of the sensor, or the nearest to that. */
    private static Size best(Size[] all, long max) {
        Size pick = null;
        double top = -1;
        for (Size s : all) {
            long n = (long) s.getWidth() * s.getHeight();
            boolean shape = Math.abs(s.getWidth() * 3 - s.getHeight() * 4) <= s.getHeight() / 10;
            double score = (shape ? 4 : 1) * (n <= max ? 1 + (double) n / max : 0.5 * max / n);
            if (score > top) { top = score; pick = s; }
        }
        return pick;
    }

    private void begin(int gen, boolean hasLight) {
        try {
            live = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            live.addTarget(preview);
            live.set(CaptureRequest.CONTROL_AF_MODE, af);
            device.createCaptureSession(Arrays.asList(preview, photos.getSurface()), new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession s) {
                    if (gen != generation) return;
                    session = s;
                    repeat();
                    Ui.MAIN.post(() -> { if (gen == generation) events.ready(hasLight); });
                }
                @Override public void onConfigureFailed(CameraCaptureSession s) { fail(gen, "The camera didn't start. Use \"Add photos\" instead."); }
            }, back);
        } catch (CameraAccessException | RuntimeException e) {
            fail(gen, "The camera didn't start. Close other camera apps and try again.");
        }
    }

    private void repeat() {
        try {
            live.set(CaptureRequest.FLASH_MODE, light ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            session.setRepeatingRequest(live.build(), new CameraCaptureSession.CaptureCallback() {
                @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest q, TotalCaptureResult r) {
                    if (!want) return;
                    Integer f = r.get(CaptureResult.CONTROL_AF_STATE);
                    boolean sharp = af == CaptureRequest.CONTROL_AF_MODE_OFF || f == null || f == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED || f == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED;
                    if (!sharp && SystemClock.uptimeMillis() - wantedAt < 800) return; // give the lens a moment, but not for ever
                    want = false;
                    take();
                }
            }, back);
        } catch (CameraAccessException | RuntimeException e) { /* it is being closed */ }
    }

    private void take() {
        try {
            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            b.addTarget(photos.getSurface());
            b.set(CaptureRequest.CONTROL_AF_MODE, af);
            b.set(CaptureRequest.FLASH_MODE, light ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            b.set(CaptureRequest.JPEG_ORIENTATION, turn); // the screen is locked upright
            b.set(CaptureRequest.JPEG_QUALITY, (byte) 92);
            session.capture(b.build(), null, back);
        } catch (CameraAccessException | RuntimeException e) { /* it is being closed */ }
    }

    /** Takes a photo as soon as the lens is sharp. */
    void snap() {
        wantedAt = SystemClock.uptimeMillis();
        want = true;
    }

    void light(boolean on) {
        light = on;
        if (back != null) back.post(() -> { if (session != null) repeat(); });
    }

    private void fail(int gen, String say) {
        Ui.MAIN.post(() -> {
            if (gen != generation) return;
            close();
            events.problem(say);
        });
    }

    void close() {
        generation++;
        want = false;
        if (thread == null) return;
        HandlerThread t = thread;
        thread = null;
        back.post(() -> {
            if (session != null) session.close();
            if (device != null) device.close();
            if (photos != null) photos.close();
            if (preview != null) preview.release();
            session = null;
            device = null;
            photos = null;
            preview = null;
        });
        t.quitSafely();
        try { t.join(1500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } // the next open must not meet the old one
        back = null;
    }
}
