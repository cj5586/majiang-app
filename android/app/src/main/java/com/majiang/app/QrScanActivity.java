package com.majiang.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 扫一扫：打开后置相机做预览，逐帧取画面里的二维码。
 * <p>
 * 用系统 Camera2 直接出帧（不引入相机第三方库），解码交给 zxing 的纯 Java 核心，
 * 全屏黑底 + 一句提示 + 一颗取消键，扫到立刻把文本回给 MainActivity，由它交回页面。
 * <p>
 * 只认二维码：房主房间页那张码里是一条 {@code http://IP:端口/?room=房号} 的网址，
 * 页面拿到的就是这条原文，自己解析出地址和房号去入座，原生这边不掺和业务。
 */
public class QrScanActivity extends Activity {

    /** 扫码结果回传的 Intent extra 名 */
    public static final String EXTRA_TEXT = "scanText";

    private static final String TAG = "QrScanActivity";

    /** 取帧目标尺寸：够看清手机屏上的码，又不至于每帧太大拖慢二值化 */
    private static final int TARGET_FRAME_WIDTH = 1280;
    private static final int TARGET_FRAME_HEIGHT = 720;

    /** 两次解码的最小间隔，避免逐帧解码把预览拖卡 */
    private static final long DECODE_INTERVAL_MS = 100;

    /** 相机预览画面 */
    private TextureView previewView;
    /** 底部提示文字 */
    private TextView hintView;

    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private ImageReader frameReader;

    /** 相机回调跑在独立线程，别占主线程 */
    private HandlerThread cameraThread;
    private Handler cameraHandler;

    /** 解码进行中标记：一帧没解完不再接下一帧 */
    private final AtomicBoolean decoding = new AtomicBoolean(false);
    /** 结果已交出去的标记：交过一次就不再重复回传 */
    private final AtomicBoolean delivered = new AtomicBoolean(false);

    private long lastDecodeAt = 0;
    private int frameWidth = TARGET_FRAME_WIDTH;
    private int frameHeight = TARGET_FRAME_HEIGHT;

    /** zxing 的多格式读取器，这里只喂二维码提示 */
    private final MultiFormatReader barcodeReader = new MultiFormatReader();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 扫码时别让屏幕自己灭掉
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // 铺满整块屏幕：刘海和导航条的位置也画上预览，否则左边会留一条黑边
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        // 横屏时系统导航条压在左边，只有隐掉系统栏预览才真正铺满
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            finishWithMessage("没有相机权限，扫不了码");
            return;
        }
        buildLayout();
        startCameraThread();
        configureBarcodeReader();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (previewView != null && previewView.isAvailable() && cameraDevice == null) {
            openCamera();
        }
    }

    @Override
    protected void onPause() {
        closeCamera();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        closeCamera();
        stopCameraThread();
        super.onDestroy();
    }

    /** 全屏黑底：预览铺满，底部一行提示，右上角一颗取消键 */
    private void buildLayout() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        previewView = new TextureView(this);
        previewView.setSurfaceTextureListener(textureListener);
        root.addView(previewView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        hintView = new TextView(this);
        hintView.setText("对准房主房间里那张二维码，扫到自动进房");
        hintView.setTextColor(Color.WHITE);
        hintView.setTextSize(15);
        hintView.setGravity(Gravity.CENTER);
        hintView.setPadding(24, 24, 24, 24);
        hintView.setBackgroundColor(0x99000000);
        FrameLayout.LayoutParams hintParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        hintParams.gravity = Gravity.BOTTOM;
        hintParams.bottomMargin = 64;
        root.addView(hintView, hintParams);

        TextView cancelView = new TextView(this);
        cancelView.setText("取消");
        cancelView.setTextColor(Color.WHITE);
        cancelView.setTextSize(16);
        cancelView.setGravity(Gravity.CENTER);
        cancelView.setPadding(32, 20, 32, 20);
        cancelView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                setResult(RESULT_CANCELED);
                finish();
            }
        });
        FrameLayout.LayoutParams cancelParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        cancelParams.gravity = Gravity.TOP | Gravity.END;
        cancelParams.topMargin = 40;
        cancelParams.rightMargin = 24;
        root.addView(cancelView, cancelParams);

        setContentView(root);
    }

    /** 解码线程：相机回调和解码都在这里排队，主线程只管画界面 */
    private void startCameraThread() {
        cameraThread = new HandlerThread("qr-scan-camera");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
    }

    /** 结束后收掉线程，重复进页面不会攒线程 */
    private void stopCameraThread() {
        if (cameraThread == null) {
            return;
        }
        cameraThread.quitSafely();
        try {
            cameraThread.join();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        cameraThread = null;
        cameraHandler = null;
    }

    /** 只解二维码，并打开「多试几次」：手举着拍，画面难免有点斜 */
    private void configureBarcodeReader() {
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        barcodeReader.setHints(hints);
    }

    /** 预览画面就绪/销毁：就绪了才去开相机，先开相机没有可画的容器 */
    private final TextureView.SurfaceTextureListener textureListener = new TextureView.SurfaceTextureListener() {
        @Override
        public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
            openCamera();
        }

        @Override
        public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
            // 预览容器尺寸变化不需要重开相机，Surface 会自己缩放
        }

        @Override
        public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
            return true;
        }

        @Override
        public void onSurfaceTextureUpdated(SurfaceTexture surface) {
            // 每帧回调都走这里，解码不在这里做（会拖慢预览）
        }
    };

    /** 开后置相机，并挂上取帧用的 ImageReader */
    private void openCamera() {
        CameraManager manager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        if (manager == null) {
            finishWithMessage("这台设备没有相机服务");
            return;
        }
        try {
            String cameraId = pickBackCameraId(manager);
            if (cameraId == null) {
                finishWithMessage("这台设备没有可用的相机");
                return;
            }
            CameraCharacteristics characteristics = manager.getCameraCharacteristics(cameraId);
            StreamConfigurationMap configMap =
                    characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (configMap != null) {
                Size frameSize = pickFrameSize(configMap.getOutputSizes(ImageFormat.YUV_420_888));
                frameWidth = frameSize.getWidth();
                frameHeight = frameSize.getHeight();
            }
            frameReader = ImageReader.newInstance(frameWidth, frameHeight, ImageFormat.YUV_420_888, 2);
            frameReader.setOnImageAvailableListener(
                    new ImageReader.OnImageAvailableListener() {
                        @Override
                        public void onImageAvailable(ImageReader reader) {
                            onFrameAvailable(reader);
                        }
                    }, cameraHandler);
            manager.openCamera(cameraId, deviceCallback, cameraHandler);
        } catch (CameraAccessException accessError) {
            Log.e(TAG, "打开相机失败", accessError);
            finishWithMessage("相机被占用或没有权限，稍后再试");
        } catch (Throwable other) {
            Log.e(TAG, "打开相机时出错", other);
            finishWithMessage("相机打不开：" + other.getClass().getSimpleName());
        }
    }

    /** 优先后置；实在没有（少数平板只有前置）就退回第一个 */
    private String pickBackCameraId(CameraManager manager) throws CameraAccessException {
        String fallbackId = null;
        for (String cameraId : manager.getCameraIdList()) {
            Integer facing = manager.getCameraCharacteristics(cameraId)
                    .get(CameraCharacteristics.LENS_FACING);
            if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                return cameraId;
            }
            if (fallbackId == null) {
                fallbackId = cameraId;
            }
        }
        return fallbackId;
    }

    /** 找一档「至少 1280×720 里最小的」取帧尺寸；都没有就退回最大的一档 */
    private Size pickFrameSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) {
            return new Size(TARGET_FRAME_WIDTH, TARGET_FRAME_HEIGHT);
        }
        Size best = null;
        for (Size size : sizes) {
            if (size.getWidth() < TARGET_FRAME_WIDTH || size.getHeight() < TARGET_FRAME_HEIGHT) {
                continue;
            }
            if (best == null
                    || size.getWidth() * size.getHeight() < best.getWidth() * best.getHeight()) {
                best = size;
            }
        }
        if (best != null) {
            return best;
        }
        Size fallback = sizes[0];
        for (Size size : sizes) {
            if (size.getWidth() * size.getHeight() > fallback.getWidth() * fallback.getHeight()) {
                fallback = size;
            }
        }
        return fallback;
    }

    /** 相机打开结果：成功就建预览会话 */
    private final CameraDevice.StateCallback deviceCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(CameraDevice device) {
            cameraDevice = device;
            startPreviewSession();
        }

        @Override
        public void onDisconnected(CameraDevice device) {
            device.close();
            cameraDevice = null;
        }

        @Override
        public void onError(CameraDevice device, int errorCode) {
            device.close();
            cameraDevice = null;
            finishWithMessage("相机出错（代码 " + errorCode + "），换台设备再试");
        }
    };

    /** 预览 + 取帧一起开会话，连续自动对焦，扫码时不用手动点 */
    private void startPreviewSession() {
        if (previewView == null || cameraDevice == null || frameReader == null) {
            return;
        }
        SurfaceTexture texture = previewView.getSurfaceTexture();
        if (texture == null) {
            return;
        }
        texture.setDefaultBufferSize(frameWidth, frameHeight);
        Surface previewSurface = new Surface(texture);
        try {
            final CaptureRequest.Builder requestBuilder =
                    cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            requestBuilder.addTarget(previewSurface);
            requestBuilder.addTarget(frameReader.getSurface());
            requestBuilder.set(CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            cameraDevice.createCaptureSession(
                    Arrays.asList(previewSurface, frameReader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession session) {
                            captureSession = session;
                            try {
                                session.setRepeatingRequest(requestBuilder.build(), null, cameraHandler);
                            } catch (CameraAccessException accessError) {
                                Log.e(TAG, "预览请求发不出去", accessError);
                            } catch (Throwable other) {
                                Log.e(TAG, "预览请求异常", other);
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession session) {
                            finishWithMessage("相机预览没建起来，退出去重试一次");
                        }
                    }, cameraHandler);
        } catch (CameraAccessException accessError) {
            Log.e(TAG, "创建预览会话失败", accessError);
            finishWithMessage("相机预览没建起来，退出去重试一次");
        } catch (Throwable other) {
            Log.e(TAG, "创建预览会话异常", other);
            finishWithMessage("相机预览没建起来：" + other.getClass().getSimpleName());
        }
    }

    /** 新的一帧到了：限速、防重入，然后交给解码 */
    private void onFrameAvailable(ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null || delivered.get()) {
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (now - lastDecodeAt < DECODE_INTERVAL_MS) {
                return;
            }
            lastDecodeAt = now;
            if (!decoding.compareAndSet(false, true)) {
                return;
            }
            try {
                decodeFrame(image);
            } finally {
                decoding.set(false);
            }
        } catch (Throwable frameError) {
            Log.w(TAG, "取帧失败", frameError);
        } finally {
            if (image != null) {
                image.close();
            }
        }
    }

    /**
     * 把一帧 YUV 的亮度平面直接喂给 zxing。
     * <p>
     * 相机的行是带 stride 的（每行尾部有补齐字节），所以按 rowStride 当「数据宽度」，
     * 再按真实宽高裁剪，不能当成紧凑数组用，否则每一行都会错位、整张图花掉。
     */
    private void decodeFrame(Image image) {
        Image.Plane luminancePlane = image.getPlanes()[0];
        ByteBuffer buffer = luminancePlane.getBuffer();
        int rowStride = luminancePlane.getRowStride();
        int width = image.getWidth();
        int height = image.getHeight();
        if (rowStride <= 0 || width <= 0 || height <= 0) {
            return;
        }
        byte[] luminance = new byte[rowStride * height];
        int readable = Math.min(buffer.remaining(), luminance.length);
        buffer.position(0);
        buffer.get(luminance, 0, readable);
        PlanarYUVLuminanceSource source =
                new PlanarYUVLuminanceSource(luminance, rowStride, height, 0, 0, width, height, false);
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
        try {
            Result result = barcodeReader.decodeWithState(bitmap);
            if (result != null && result.getText() != null && !result.getText().isEmpty()) {
                deliverResult(result.getText());
            }
        } catch (NotFoundException notFound) {
            // 这一帧画面里没对上码，等下一帧
        } catch (Throwable decodeError) {
            Log.w(TAG, "解码出错", decodeError);
        } finally {
            barcodeReader.reset();
        }
    }

    /** 扫到了：只回传一次，然后自己关掉页面 */
    private void deliverResult(final String text) {
        if (!delivered.compareAndSet(false, true)) {
            return;
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Intent result = new Intent();
                result.putExtra(EXTRA_TEXT, text);
                setResult(RESULT_OK, result);
                finish();
            }
        });
    }

    /** 出错时给用户一句人话，再把结果按「取消」交回去，别让页面干等 */
    private void finishWithMessage(final String message) {
        Log.w(TAG, message);
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (hintView != null) {
                    hintView.setText(message);
                }
                setResult(RESULT_CANCELED);
                finish();
            }
        });
    }

    /** 关掉会话与设备；重复调用安全（Activity 的 onPause / onDestroy 都会来一次） */
    private void closeCamera() {
        if (captureSession != null) {
            try {
                captureSession.close();
            } catch (Throwable closeError) {
                Log.w(TAG, "关预览会话失败", closeError);
            }
            captureSession = null;
        }
        if (cameraDevice != null) {
            try {
                cameraDevice.close();
            } catch (Throwable closeError) {
                Log.w(TAG, "关相机失败", closeError);
            }
            cameraDevice = null;
        }
        if (frameReader != null) {
            try {
                frameReader.close();
            } catch (Throwable closeError) {
                Log.w(TAG, "关取帧器失败", closeError);
            }
            frameReader = null;
        }
    }
}
