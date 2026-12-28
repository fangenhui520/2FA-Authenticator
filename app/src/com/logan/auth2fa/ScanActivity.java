package com.logan.auth2fa;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.hardware.camera2.*;
import android.media.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import java.nio.ByteBuffer;
import java.util.*;

public class ScanActivity extends Activity {
    TextureView preview;
    CameraDevice camera;
    CameraCaptureSession session;
    ImageReader reader;
    HandlerThread thread;
    Handler bg;
    volatile boolean done = false;
    MultiFormatReader decoder = new MultiFormatReader();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        preview = new TextureView(this);
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        TextView tip = new TextView(this);
        tip.setText("把二维码放进框里\n支持 otpauth:// 和 Google 转移二维码");
        tip.setTextColor(Color.WHITE); tip.setTextSize(16); tip.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(-1, -2);
        tlp.gravity = Gravity.BOTTOM; tlp.bottomMargin = 90;
        root.addView(tip, tlp);
        View frame = new View(this);
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setStroke(4, Color.WHITE); gd.setCornerRadius(24);
        frame.setBackground(gd);
        int size = (int) (getResources().getDisplayMetrics().widthPixels * 0.72);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(size, size);
        flp.gravity = Gravity.CENTER;
        root.addView(frame, flp);
        setContentView(root);
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        decoder.setHints(hints);
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) { openCamera(); }
            public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) {}
            public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { return true; }
            public void onSurfaceTextureUpdated(SurfaceTexture s) {}
        });
    }

    void openCamera() {
        thread = new HandlerThread("cam"); thread.start();
        bg = new Handler(thread.getLooper());
        CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
        try {
            String id = null;
            for (String cid : cm.getCameraIdList()) {
                Integer facing = cm.getCameraCharacteristics(cid).get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) { id = cid; break; }
            }
            if (id == null) id = cm.getCameraIdList()[0];
            reader = ImageReader.newInstance(1280, 720, ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(r -> {
                Image img = r.acquireLatestImage();
                if (img == null) return;
                try { if (!done) decode(img); } finally { img.close(); }
            }, bg);
            cm.openCamera(id, new CameraDevice.StateCallback() {
                public void onOpened(CameraDevice c) { camera = c; startPreview(); }
                public void onDisconnected(CameraDevice c) { c.close(); }
                public void onError(CameraDevice c, int e) { c.close(); }
            }, bg);
        } catch (Exception e) {
            Toast.makeText(this, "打开相机失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
            finish();
        }
    }

    void startPreview() {
        try {
            SurfaceTexture st = preview.getSurfaceTexture();
            st.setDefaultBufferSize(1280, 720);
            Surface surface = new Surface(st);
            camera.createCaptureSession(Arrays.asList(surface, reader.getSurface()),
                new CameraCaptureSession.StateCallback() {
                    public void onConfigured(CameraCaptureSession s) {
                        session = s;
                        try {
                            CaptureRequest.Builder req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                            req.addTarget(surface); req.addTarget(reader.getSurface());
                            req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                            s.setRepeatingRequest(req.build(), null, bg);
                        } catch (Exception ignored) {}
                    }
                    public void onConfigureFailed(CameraCaptureSession s) {}
                }, bg);
        } catch (Exception ignored) {}
    }

    void decode(Image img) {
        Image.Plane plane = img.getPlanes()[0];
        ByteBuffer buf = plane.getBuffer();
        int w = img.getWidth(), h = img.getHeight();
        int rowStride = plane.getRowStride(), pixStride = plane.getPixelStride();
        byte[] data = new byte[w * h];
        if (pixStride == 1 && rowStride == w) {
            buf.get(data, 0, Math.min(data.length, buf.remaining()));
        } else {
            byte[] row = new byte[rowStride];
            for (int y = 0; y < h; y++) {
                buf.position(y * rowStride);
                buf.get(row, 0, Math.min(rowStride, buf.remaining()));
                for (int x = 0; x < w; x++) data[y * w + x] = row[x * pixStride];
            }
        }
        // camera sensor is landscape; QR is rotation-invariant enough for zxing, try as-is then rotated
        String text = tryDecode(data, w, h);
        if (text == null) {
            byte[] rot = new byte[w * h];
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++)
                    rot[x * h + (h - 1 - y)] = data[y * w + x];
            text = tryDecode(rot, h, w);
        }
        if (text != null) {
            done = true;
            final String result = text;
            runOnUiThread(() -> {
                Intent i = new Intent();
                i.putExtra("qr", result);
                setResult(RESULT_OK, i);
                finish();
            });
        }
    }

    String tryDecode(byte[] data, int w, int h) {
        try {
            PlanarYUVLuminanceSource src = new PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false);
            return decoder.decodeWithState(new BinaryBitmap(new HybridBinarizer(src))).getText();
        } catch (Exception e) {
            return null;
        } finally {
            decoder.reset();
        }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        try { if (session != null) session.close(); } catch (Exception ignored) {}
        try { if (camera != null) camera.close(); } catch (Exception ignored) {}
        try { if (reader != null) reader.close(); } catch (Exception ignored) {}
        if (thread != null) thread.quitSafely();
    }
}
