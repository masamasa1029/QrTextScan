package jp.masamasa1029.qrtextscan;

import android.content.Context;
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
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.ReaderException;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.EnumMap;
import java.util.Map;

/**
 * カメラ映像から QR コードを読み取る担当。
 *
 * <p>用語ガイド:</p>
 * <ul>
 *   <li>Camera2: Android 標準のカメラ API。プレビュー表示と
 *       フレーム取得を別々に制御できる。</li>
 *   <li>TextureView: カメラ映像を表示するための View。</li>
 *   <li>ImageReader: カメラのフレームを画像として受け取る仕組み。
 *       ここでは YUV 形式で受け取る。</li>
 *   <li>YUV: 明るさ (Y) と色差 (U/V) で表す画像形式。QR の読み取りには
 *       明るさだけあればよいので、Y の面だけを使う。</li>
 *   <li>ZXing: QR コードの生成・読み取りライブラリ。ここでは
 *       読み取り側 (MultiFormatReader) を使い、QR コードと
 *       1次元バーコードの両方を読む。</li>
 *   <li>センサー向き (SENSOR_ORIENTATION): カメラセンサーが物理的に
 *       何度回転して取り付けられているか。映像を正しい向きに直すのに使う。</li>
 * </ul>
 *
 * <p>流れ: 背面カメラを開き、プレビューを表示しながらフレームを
 * 受け取り、中央部分を切り取って ZXing で読み取る。読めたら
 * コールバックで知らせて読み取りを止める。</p>
 *
 * <p>カメラ権限の確認は呼び出し側 (MainActivity) が行う前提。</p>
 */
public class QrScanner {

    /** 読み取り結果やエラーを呼び出し側へ知らせるコールバック。 */
    public interface Callback {
        /** QR コードが読めたときに呼ばれる (メインスレッド)。 */
        void onQrDecoded(String decodedText);

        /** カメラが使えないときに呼ばれる (メインスレッド)。 */
        void onCameraError(String errorMessage);
    }

    /** フレームを読み取る間隔の下限 (ミリ秒)。負荷を抑えるため。 */
    private static final long DECODE_INTERVAL_MILLIS = 150;

    /** 読み取りに使う中央部分の割合 (横方向)。バーコードは横長なので広めに取る。 */
    private static final double DECODE_CROP_WIDTH_RATIO = 0.9;

    /** 読み取りに使う中央部分の割合 (縦方向)。 */
    private static final double DECODE_CROP_HEIGHT_RATIO = 0.6;

    /** 読み取る形式。QR コードと主な1次元バーコード。 */
    private static final List<BarcodeFormat> SUPPORTED_FORMATS = Arrays.asList(
            BarcodeFormat.QR_CODE,
            BarcodeFormat.EAN_13,
            BarcodeFormat.EAN_8,
            BarcodeFormat.UPC_A,
            BarcodeFormat.UPC_E,
            BarcodeFormat.CODE_128,
            BarcodeFormat.CODE_39,
            BarcodeFormat.ITF,
            BarcodeFormat.CODABAR);

    private final Context context;
    private final AspectRatioTextureView previewTextureView;
    private final Callback callback;

    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private ImageReader frameImageReader;
    private CaptureRequest.Builder previewRequestBuilder;

    private String backCameraId;
    private int sensorOrientationDegrees;
    private boolean flashAvailable;
    private Size previewSize;

    /** 読み取り中かどうか。読めたら false になり、再開指示で true に戻る。 */
    private volatile boolean scanningEnabled = true;

    /** ライト (トーチ) が点いているかどうか。 */
    private boolean torchEnabled = false;

    private long lastDecodeAttemptMillis = 0;

    public QrScanner(Context context, AspectRatioTextureView previewTextureView, Callback callback) {
        this.context = context;
        this.previewTextureView = previewTextureView;
        this.callback = callback;
    }

    /** カメラを開始する。画面が表示されている間だけ呼ぶこと。 */
    public void start() {
        cameraThread = new HandlerThread("qr-camera");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());

        if (previewTextureView.isAvailable()) {
            openCamera();
        } else {
            previewTextureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override
                public void onSurfaceTextureAvailable(SurfaceTexture surfaceTexture,
                                                      int width, int height) {
                    openCamera();
                }

                @Override
                public void onSurfaceTextureSizeChanged(SurfaceTexture surfaceTexture,
                                                        int width, int height) {
                    // 縦向き固定なので、大きさ変更時の特別な処理はしない。
                }

                @Override
                public boolean onSurfaceTextureDestroyed(SurfaceTexture surfaceTexture) {
                    return true;
                }

                @Override
                public void onSurfaceTextureUpdated(SurfaceTexture surfaceTexture) {
                    // フレームごとの通知は使わない。
                }
            });
        }
    }

    /** カメラを止めて後片付けする。画面を離れるときに呼ぶこと。 */
    public void stop() {
        if (captureSession != null) {
            captureSession.close();
            captureSession = null;
        }
        if (cameraDevice != null) {
            cameraDevice.close();
            cameraDevice = null;
        }
        if (frameImageReader != null) {
            frameImageReader.close();
            frameImageReader = null;
        }
        if (cameraThread != null) {
            cameraThread.quitSafely();
            cameraThread = null;
            cameraHandler = null;
        }
        torchEnabled = false;
    }

    /** 読み取りを再開する (結果表示のあと「もう一度読み取る」用)。 */
    public void resumeScanning() {
        scanningEnabled = true;
    }

    /** 読み取りを止める (画像ファイルから読めたときなど)。 */
    public void pauseScanning() {
        scanningEnabled = false;
    }

    /** ライトが使える端末かどうか。 */
    public boolean isFlashAvailable() {
        return flashAvailable;
    }

    /**
     * ライトの点灯/消灯を切り替える。
     *
     * @return 切り替え後の状態 (true = 点灯)
     */
    public boolean toggleTorch() {
        torchEnabled = !torchEnabled;
        applyPreviewRequest();
        return torchEnabled;
    }

    /** 背面カメラを探して開く。 */
    private void openCamera() {
        CameraManager cameraManager =
                (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        if (cameraManager == null) {
            notifyCameraError("カメラサービスが使えません");
            return;
        }
        try {
            if (!chooseBackCamera(cameraManager)) {
                notifyCameraError("背面カメラが見つかりません");
                return;
            }
            cameraManager.openCamera(backCameraId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice openedCameraDevice) {
                    cameraDevice = openedCameraDevice;
                    createCaptureSession();
                }

                @Override
                public void onDisconnected(CameraDevice disconnectedCameraDevice) {
                    disconnectedCameraDevice.close();
                    cameraDevice = null;
                }

                @Override
                public void onError(CameraDevice errorCameraDevice, int errorCode) {
                    errorCameraDevice.close();
                    cameraDevice = null;
                    notifyCameraError("カメラでエラーが発生しました (コード " + errorCode + ")");
                }
            }, cameraHandler);
        } catch (CameraAccessException | SecurityException exception) {
            notifyCameraError("カメラを開けませんでした");
        }
    }

    /**
     * 背面カメラを選び、センサー向き・ライト有無・プレビューサイズを決める。
     *
     * @return 背面カメラが見つかれば true
     */
    private boolean chooseBackCamera(CameraManager cameraManager) throws CameraAccessException {
        for (String cameraId : cameraManager.getCameraIdList()) {
            CameraCharacteristics characteristics =
                    cameraManager.getCameraCharacteristics(cameraId);
            Integer lensFacing = characteristics.get(CameraCharacteristics.LENS_FACING);
            if (lensFacing == null || lensFacing != CameraCharacteristics.LENS_FACING_BACK) {
                continue;
            }
            backCameraId = cameraId;
            Integer sensorOrientation =
                    characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sensorOrientationDegrees = (sensorOrientation == null) ? 0 : sensorOrientation;
            Boolean flashInfoAvailable =
                    characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            flashAvailable = flashInfoAvailable != null && flashInfoAvailable;

            StreamConfigurationMap streamConfigurationMap =
                    characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (streamConfigurationMap == null) {
                return false;
            }
            previewSize = choosePreviewSize(
                    streamConfigurationMap.getOutputSizes(SurfaceTexture.class));
            return previewSize != null;
        }
        return false;
    }

    /**
     * プレビューサイズを選ぶ。読み取りには 1280x720 程度で十分なので、
     * 1920x1080 以下で 16:9 に最も近いものを選ぶ。
     */
    private Size choosePreviewSize(Size[] availableSizes) {
        if (availableSizes == null || availableSizes.length == 0) {
            return null;
        }
        Size bestSize = null;
        double bestAspectDifference = Double.MAX_VALUE;
        for (Size candidateSize : availableSizes) {
            if (candidateSize.getWidth() > 1920 || candidateSize.getHeight() > 1080) {
                continue;
            }
            double aspectRatio = (double) candidateSize.getWidth() / candidateSize.getHeight();
            double aspectDifference = Math.abs(aspectRatio - 16.0 / 9.0);
            boolean betterAspect = aspectDifference < bestAspectDifference - 0.01;
            boolean sameAspectButLarger = Math.abs(aspectDifference - bestAspectDifference) <= 0.01
                    && bestSize != null
                    && candidateSize.getWidth() * candidateSize.getHeight()
                            > bestSize.getWidth() * bestSize.getHeight();
            if (bestSize == null || betterAspect || sameAspectButLarger) {
                bestSize = candidateSize;
                bestAspectDifference = aspectDifference;
            }
        }
        return (bestSize != null) ? bestSize : availableSizes[0];
    }

    /** プレビュー表示とフレーム取得のセッションを作る。 */
    private void createCaptureSession() {
        try {
            SurfaceTexture previewSurfaceTexture = previewTextureView.getSurfaceTexture();
            if (previewSurfaceTexture == null) {
                notifyCameraError("プレビューを表示できませんでした");
                return;
            }
            previewSurfaceTexture.setDefaultBufferSize(
                    previewSize.getWidth(), previewSize.getHeight());
            Surface previewSurface = new Surface(previewSurfaceTexture);

            // 縦向き表示なので、プレビューの縦横比は幅と高さを入れ替える。
            previewTextureView.post(() -> previewTextureView.setAspectRatio(
                    previewSize.getHeight(), previewSize.getWidth()));

            frameImageReader = ImageReader.newInstance(
                    previewSize.getWidth(), previewSize.getHeight(),
                    ImageFormat.YUV_420_888, 2);
            frameImageReader.setOnImageAvailableListener(
                    this::onFrameAvailable, cameraHandler);

            previewRequestBuilder =
                    cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            previewRequestBuilder.addTarget(previewSurface);
            previewRequestBuilder.addTarget(frameImageReader.getSurface());
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);

            cameraDevice.createCaptureSession(
                    Arrays.asList(previewSurface, frameImageReader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession configuredSession) {
                            captureSession = configuredSession;
                            applyPreviewRequest();
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession failedSession) {
                            notifyCameraError("カメラの初期化に失敗しました");
                        }
                    },
                    cameraHandler);
        } catch (CameraAccessException exception) {
            notifyCameraError("カメラの初期化に失敗しました");
        }
    }

    /** 現在の設定 (ライト含む) でプレビューを流し続けるよう指示する。 */
    private void applyPreviewRequest() {
        if (captureSession == null || previewRequestBuilder == null) {
            return;
        }
        previewRequestBuilder.set(CaptureRequest.FLASH_MODE,
                torchEnabled ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
        try {
            captureSession.setRepeatingRequest(
                    previewRequestBuilder.build(), null, cameraHandler);
        } catch (CameraAccessException exception) {
            notifyCameraError("カメラ映像を取得できませんでした");
        }
    }

    /** フレームが届くたびに呼ばれる。間引きながら QR 読み取りを試す。 */
    private void onFrameAvailable(ImageReader imageReader) {
        Image frameImage = imageReader.acquireLatestImage();
        if (frameImage == null) {
            return;
        }
        try {
            if (!scanningEnabled) {
                return;
            }
            long nowMillis = System.currentTimeMillis();
            if (nowMillis - lastDecodeAttemptMillis < DECODE_INTERVAL_MILLIS) {
                return;
            }
            lastDecodeAttemptMillis = nowMillis;

            String decodedText = tryDecodeFrame(frameImage);
            if (decodedText != null) {
                scanningEnabled = false;
                previewTextureView.post(() -> callback.onQrDecoded(decodedText));
            }
        } finally {
            frameImage.close();
        }
    }

    /**
     * 1フレームから QR コードの読み取りを試す。
     *
     * @return 読めたテキスト。読めなければ null
     */
    private String tryDecodeFrame(Image frameImage) {
        int frameWidth = frameImage.getWidth();
        int frameHeight = frameImage.getHeight();
        byte[] luminanceBytes = extractLuminancePlane(frameImage);

        // センサーの向きと画面の向きから、映像を正立させる回転角を求める。
        int displayRotationDegrees = getDisplayRotationDegrees();
        int rotationDegrees =
                (sensorOrientationDegrees - displayRotationDegrees + 360) % 360;
        byte[] uprightLuminanceBytes =
                rotateLuminance(luminanceBytes, frameWidth, frameHeight, rotationDegrees);
        int uprightWidth = (rotationDegrees % 180 == 0) ? frameWidth : frameHeight;
        int uprightHeight = (rotationDegrees % 180 == 0) ? frameHeight : frameWidth;

        // 中央部分だけを切り取って読む (ガイド枠の範囲に合わせ、負荷も下げる)。
        int cropWidth = (int) (uprightWidth * DECODE_CROP_WIDTH_RATIO);
        int cropHeight = (int) (uprightHeight * DECODE_CROP_HEIGHT_RATIO);
        int cropLeft = (uprightWidth - cropWidth) / 2;
        int cropTop = (uprightHeight - cropHeight) / 2;
        PlanarYUVLuminanceSource luminanceSource = new PlanarYUVLuminanceSource(
                uprightLuminanceBytes, uprightWidth, uprightHeight,
                cropLeft, cropTop, cropWidth, cropHeight, false);
        return decodeLuminanceSource(luminanceSource);
    }

    /**
     * 明るさ情報から QR コード / バーコードの読み取りを試す。
     * カメラフレームと画像ファイルの両方で使う共通処理。
     * 白黒反転した QR コードも読めるよう ALSO_INVERTED を付ける。
     *
     * @return 読めたテキスト。読めなければ null
     */
    public static String decodeLuminanceSource(LuminanceSource luminanceSource) {
        BinaryBitmap binaryBitmap = new BinaryBitmap(new HybridBinarizer(luminanceSource));
        Map<DecodeHintType, Object> decodeHints = new EnumMap<>(DecodeHintType.class);
        decodeHints.put(DecodeHintType.POSSIBLE_FORMATS, SUPPORTED_FORMATS);
        decodeHints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        decodeHints.put(DecodeHintType.ALSO_INVERTED, Boolean.TRUE);
        try {
            Result decodeResult = new MultiFormatReader().decode(binaryBitmap, decodeHints);
            return decodeResult.getText();
        } catch (ReaderException exception) {
            return null;
        }
    }

    /** YUV 画像から明るさ (Y) の面だけを取り出し、詰めた配列にする。 */
    private byte[] extractLuminancePlane(Image frameImage) {
        Image.Plane luminancePlane = frameImage.getPlanes()[0];
        ByteBuffer luminanceBuffer = luminancePlane.getBuffer();
        int rowStride = luminancePlane.getRowStride();
        int pixelStride = luminancePlane.getPixelStride();
        int width = frameImage.getWidth();
        int height = frameImage.getHeight();

        byte[] luminanceBytes = new byte[width * height];
        if (pixelStride == 1 && rowStride == width) {
            luminanceBuffer.get(luminanceBytes);
            return luminanceBytes;
        }
        // 行の末尾に余分なバイトがある場合は、1行ずつ詰め直す。
        byte[] rowBytes = new byte[rowStride];
        for (int y = 0; y < height; y++) {
            luminanceBuffer.position(y * rowStride);
            int readableBytes = Math.min(rowStride, luminanceBuffer.remaining());
            luminanceBuffer.get(rowBytes, 0, readableBytes);
            if (pixelStride == 1) {
                System.arraycopy(rowBytes, 0, luminanceBytes, y * width, width);
            } else {
                for (int x = 0; x < width; x++) {
                    luminanceBytes[y * width + x] = rowBytes[x * pixelStride];
                }
            }
        }
        return luminanceBytes;
    }

    /** 画面の現在の回転角 (0/90/180/270) を返す。縦向き固定なので通常は 0。 */
    private int getDisplayRotationDegrees() {
        if (previewTextureView.getDisplay() == null) {
            return 0;
        }
        switch (previewTextureView.getDisplay().getRotation()) {
            case Surface.ROTATION_90:
                return 90;
            case Surface.ROTATION_180:
                return 180;
            case Surface.ROTATION_270:
                return 270;
            default:
                return 0;
        }
    }

    /**
     * 明るさの配列を時計回りに回転させる。
     * 回転角は 0/90/180/270 のいずれか。それ以外はそのまま返す。
     */
    public static byte[] rotateLuminance(byte[] luminanceBytes, int width, int height,
                                         int rotationDegrees) {
        if (rotationDegrees == 0) {
            return luminanceBytes;
        }
        byte[] rotatedBytes = new byte[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int sourceIndex = y * width + x;
                int destinationIndex;
                switch (rotationDegrees) {
                    case 90:
                        // (x, y) -> (height - 1 - y, x)。新しい幅は height。
                        destinationIndex = x * height + (height - 1 - y);
                        break;
                    case 180:
                        destinationIndex = (height - 1 - y) * width + (width - 1 - x);
                        break;
                    case 270:
                        // (x, y) -> (y, width - 1 - x)。新しい幅は height。
                        destinationIndex = (width - 1 - x) * height + y;
                        break;
                    default:
                        return luminanceBytes;
                }
                rotatedBytes[destinationIndex] = luminanceBytes[sourceIndex];
            }
        }
        return rotatedBytes;
    }

    /** エラーをメインスレッドで知らせる。 */
    private void notifyCameraError(String errorMessage) {
        previewTextureView.post(() -> callback.onCameraError(errorMessage));
    }
}
