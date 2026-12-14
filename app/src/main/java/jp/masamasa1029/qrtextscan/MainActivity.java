package jp.masamasa1029.qrtextscan;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.util.regex.Pattern;

/**
 * アプリの唯一の画面。QR コードを読み取り、結果の扱いを選べる。
 *
 * <p>用語ガイド:</p>
 * <ul>
 *   <li>ランタイム権限: カメラのように、使うときにユーザーの許可が
 *       要る権限。許可されなければカメラは開けない。</li>
 *   <li>ACTION_VIEW: URL などを「開く」ための Intent。ブラウザや
 *       電話アプリなど、対応するアプリが起動する。</li>
 *   <li>ACTION_SEND: テキストを他のアプリへ「共有」するための Intent。</li>
 *   <li>エッジトゥエッジ: targetSdk 35 で、ステータスバーの裏まで
 *       画面が描画される仕様。バーの高さ分だけ余白を足して対処する。</li>
 * </ul>
 *
 * <p>動作:</p>
 * <ol>
 *   <li>カメラ権限を確認し、背面カメラの映像を表示して読み取り続ける。</li>
 *   <li>読めたら音を鳴らして結果を表示し、「開く」「コピー」
 *       「テキストを共有」「もう一度読み取る」を選べるようにする。</li>
 *   <li>「開く」は URL などの開ける形式のときだけ有効にする。</li>
 * </ol>
 */
public class MainActivity extends Activity implements QrScanner.Callback {

    /** カメラ権限リクエストのコード。 */
    private static final int REQUEST_CAMERA_PERMISSION = 1;

    /**
     * 「開く」が使える形式かどうかの判定パターン。
     * http: や tel: のようなスキーム付きの文字列に一致する。
     */
    private static final Pattern OPENABLE_TEXT_PATTERN =
            Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*:\\S+$");

    private AspectRatioTextureView cameraPreviewView;
    private TextView statusTextView;
    private TextView resultTextView;
    private Button openButton;
    private Button copyButton;
    private Button shareTextButton;
    private Button rescanButton;
    private Button torchButton;
    private Button openSettingsButton;

    private QrScanner qrScanner;

    /** 読み取り結果のテキスト。まだ読めていなければ null。 */
    private String scannedText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // エッジトゥエッジ対策: バーの高さ分だけ上下の余白を足す。
        View rootLayout = findViewById(R.id.root_layout);
        rootLayout.setOnApplyWindowInsetsListener((view, windowInsets) -> {
            view.setPadding(
                    view.getPaddingLeft(),
                    windowInsets.getSystemWindowInsetTop(),
                    view.getPaddingRight(),
                    windowInsets.getSystemWindowInsetBottom());
            return windowInsets;
        });

        cameraPreviewView = findViewById(R.id.camera_preview);
        statusTextView = findViewById(R.id.status_text);
        resultTextView = findViewById(R.id.result_text);
        openButton = findViewById(R.id.button_open);
        copyButton = findViewById(R.id.button_copy);
        shareTextButton = findViewById(R.id.button_share_text);
        rescanButton = findViewById(R.id.button_rescan);
        torchButton = findViewById(R.id.button_torch);
        openSettingsButton = findViewById(R.id.button_open_settings);

        openButton.setOnClickListener(view -> openScannedText());
        copyButton.setOnClickListener(view -> copyScannedText());
        shareTextButton.setOnClickListener(view -> shareScannedText());
        rescanButton.setOnClickListener(view -> rescan());
        torchButton.setOnClickListener(view -> toggleTorch());
        openSettingsButton.setOnClickListener(view -> openAppSettings());

        updateResultButtons();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (checkSelfPermission(Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            openSettingsButton.setVisibility(View.GONE);
            startScanner();
        } else {
            requestPermissions(
                    new String[]{Manifest.permission.CAMERA}, REQUEST_CAMERA_PERMISSION);
        }
    }

    @Override
    protected void onPause() {
        stopScanner();
        super.onPause();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_CAMERA_PERMISSION) {
            return;
        }
        if (grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            openSettingsButton.setVisibility(View.GONE);
            startScanner();
        } else {
            statusTextView.setText("カメラ権限がないため読み取れません");
            openSettingsButton.setVisibility(View.VISIBLE);
        }
    }

    /** スキャナーを作って開始する。既に開始済みなら何もしない。 */
    private void startScanner() {
        if (qrScanner != null) {
            return;
        }
        statusTextView.setText(R.string.status_scanning);
        qrScanner = new QrScanner(this, cameraPreviewView, this);
        qrScanner.start();
    }

    /** スキャナーを止める。 */
    private void stopScanner() {
        if (qrScanner != null) {
            qrScanner.stop();
            qrScanner = null;
        }
        torchButton.setText(R.string.button_torch_on);
    }

    /** QR コードが読めたときの処理。音を鳴らして結果を表示する。 */
    @Override
    public void onQrDecoded(String decodedText) {
        scannedText = decodedText;
        resultTextView.setText(decodedText);
        statusTextView.setText(R.string.status_scanned);
        updateResultButtons();
        playBeep();
    }

    /** カメラが使えないときの処理。理由を表示する。 */
    @Override
    public void onCameraError(String errorMessage) {
        statusTextView.setText(errorMessage);
    }

    /** 結果ボタンの有効/無効を、読み取り状態に合わせる。 */
    private void updateResultButtons() {
        boolean hasResult = (scannedText != null);
        openButton.setEnabled(hasResult && isOpenableText(scannedText));
        copyButton.setEnabled(hasResult);
        shareTextButton.setEnabled(hasResult);
        rescanButton.setEnabled(hasResult);
    }

    /**
     * 「開く」が使えるテキストかどうか。
     * URL や tel: のようなスキーム付きで、Wi-Fi 設定形式 (WIFI:) では
     * ないものを開けるものとする。
     */
    public static boolean isOpenableText(String text) {
        if (text == null) {
            return false;
        }
        String trimmedText = text.trim();
        if (trimmedText.regionMatches(true, 0, "WIFI:", 0, 5)) {
            return false;
        }
        return OPENABLE_TEXT_PATTERN.matcher(trimmedText).matches();
    }

    /** 読み取り結果を開く (ブラウザや対応アプリを起動する)。 */
    private void openScannedText() {
        if (scannedText == null) {
            return;
        }
        Intent viewIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(scannedText.trim()));
        try {
            startActivity(viewIntent);
        } catch (ActivityNotFoundException exception) {
            Toast.makeText(this, "開けるアプリがありません", Toast.LENGTH_SHORT).show();
        }
    }

    /** 読み取り結果をクリップボードへコピーする。 */
    private void copyScannedText() {
        if (scannedText == null) {
            return;
        }
        ClipboardManager clipboardManager =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboardManager == null) {
            return;
        }
        clipboardManager.setPrimaryClip(ClipData.newPlainText("QRコード", scannedText));
        Toast.makeText(this, "コピーしました", Toast.LENGTH_SHORT).show();
    }

    /** 読み取り結果をテキストとして他のアプリへ共有する。 */
    private void shareScannedText() {
        if (scannedText == null) {
            return;
        }
        Intent shareIntent = new Intent(Intent.ACTION_SEND);
        shareIntent.setType("text/plain");
        shareIntent.putExtra(Intent.EXTRA_TEXT, scannedText);
        startActivity(Intent.createChooser(shareIntent, "テキストを共有"));
    }

    /** 結果を消して、もう一度読み取りを始める。 */
    private void rescan() {
        scannedText = null;
        resultTextView.setText(R.string.result_empty);
        statusTextView.setText(R.string.status_scanning);
        updateResultButtons();
        if (qrScanner != null) {
            qrScanner.resumeScanning();
        }
    }

    /** ライトの点灯/消灯を切り替える。 */
    private void toggleTorch() {
        if (qrScanner == null) {
            return;
        }
        if (!qrScanner.isFlashAvailable()) {
            Toast.makeText(this, "この端末ではライトが使えません", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean torchOn = qrScanner.toggleTorch();
        torchButton.setText(torchOn ? R.string.button_torch_off : R.string.button_torch_on);
    }

    /** アプリの設定画面を開く (カメラ権限を許可してもらうため)。 */
    private void openAppSettings() {
        Intent settingsIntent = new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName()));
        startActivity(settingsIntent);
    }

    /** 読み取り成功の短い音を鳴らす。 */
    private void playBeep() {
        ToneGenerator toneGenerator =
                new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80);
        toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
        // 音が終わる頃に解放する。
        resultTextView.postDelayed(toneGenerator::release, 300);
    }
}
