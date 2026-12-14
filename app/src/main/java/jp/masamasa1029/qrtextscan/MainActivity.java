package jp.masamasa1029.qrtextscan;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiNetworkSuggestion;
import android.os.Build;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.RGBLuminanceSource;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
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

    /** 画像ファイル選択のリクエストコード。 */
    private static final int REQUEST_PICK_IMAGE = 2;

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
    private Button pickImageButton;
    private Button openSettingsButton;

    private QrScanner qrScanner;

    /** 読み取り結果のテキスト。まだ読めていなければ null。 */
    private String scannedText;

    /** Wi-Fi QR コードだった場合の解析結果。それ以外は null。 */
    private WifiQrParser.WifiConfig scannedWifiConfig;

    /** 連絡先 QR コードだった場合の解析結果。それ以外は null。 */
    private VCardParser.ContactInfo scannedContactInfo;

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
        pickImageButton = findViewById(R.id.button_pick_image);
        openSettingsButton = findViewById(R.id.button_open_settings);

        openButton.setOnClickListener(view -> openScannedText());
        copyButton.setOnClickListener(view -> copyScannedText());
        shareTextButton.setOnClickListener(view -> shareScannedText());
        rescanButton.setOnClickListener(view -> rescan());
        torchButton.setOnClickListener(view -> toggleTorch());
        pickImageButton.setOnClickListener(view -> pickImageFile());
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
        scannedWifiConfig = WifiQrParser.parse(decodedText);
        scannedContactInfo = VCardParser.parse(decodedText);
        if (qrScanner != null) {
            qrScanner.pauseScanning();
        }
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
        boolean isWifiResult = (scannedWifiConfig != null);
        boolean isContactResult = (scannedContactInfo != null);
        // Wi-Fi / 連絡先 QR コードのときは「開く」ボタンが専用ボタンになる。
        if (isWifiResult) {
            openButton.setText("Wi-Fiに接続");
        } else if (isContactResult) {
            openButton.setText("連絡先に追加");
        } else {
            openButton.setText(R.string.button_open);
        }
        openButton.setEnabled(hasResult
                && (isWifiResult || isContactResult || isOpenableText(scannedText)));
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
        if (scannedWifiConfig != null) {
            connectToScannedWifi();
            return;
        }
        if (scannedContactInfo != null) {
            addScannedContact();
            return;
        }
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

    /**
     * 読み取った Wi-Fi ネットワークへの接続をシステムに依頼する。
     * Android 10 以降はシステムの接続確認画面が出て、許可すると
     * 保存・接続される。Android 9 ではパスワードをコピーして
     * Wi-Fi 設定画面を開くところまでを行う。
     */
    private void connectToScannedWifi() {
        WifiQrParser.WifiConfig wifiConfig = scannedWifiConfig;
        if (wifiConfig.securityType.equals("WEP")) {
            Toast.makeText(this, "WEP形式には対応していません", Toast.LENGTH_SHORT).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiNetworkSuggestion.Builder suggestionBuilder =
                    new WifiNetworkSuggestion.Builder().setSsid(wifiConfig.ssid);
            if (!wifiConfig.isOpenNetwork()) {
                if (wifiConfig.securityType.contains("WPA3")
                        || wifiConfig.securityType.contains("SAE")) {
                    suggestionBuilder.setWpa3Passphrase(wifiConfig.password);
                } else {
                    suggestionBuilder.setWpa2Passphrase(wifiConfig.password);
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wifiConfig.hiddenSsid) {
                suggestionBuilder.setIsHiddenSsid(true);
            }
            ArrayList<WifiNetworkSuggestion> suggestionList = new ArrayList<>();
            suggestionList.add(suggestionBuilder.build());

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Android 11 以降: システムの「ネットワークを追加」画面を開く。
                Intent addNetworksIntent = new Intent(Settings.ACTION_WIFI_ADD_NETWORKS);
                addNetworksIntent.putParcelableArrayListExtra(
                        Settings.EXTRA_WIFI_NETWORK_LIST, suggestionList);
                try {
                    startActivity(addNetworksIntent);
                } catch (ActivityNotFoundException exception) {
                    Toast.makeText(this, "Wi-Fi設定画面を開けませんでした",
                            Toast.LENGTH_SHORT).show();
                }
            } else {
                // Android 10: 接続候補として提案し、システムの通知で許可してもらう。
                WifiManager wifiManager =
                        (WifiManager) getApplicationContext()
                                .getSystemService(Context.WIFI_SERVICE);
                int status = (wifiManager == null)
                        ? WifiManager.STATUS_NETWORK_SUGGESTIONS_ERROR_INTERNAL
                        : wifiManager.addNetworkSuggestions(suggestionList);
                if (status == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS) {
                    Toast.makeText(this, "通知から接続を許可してください",
                            Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, "接続候補の登録に失敗しました",
                            Toast.LENGTH_SHORT).show();
                }
            }
        } else {
            // Android 9: パスワードをコピーして Wi-Fi 設定画面を開く。
            if (!wifiConfig.password.isEmpty()) {
                ClipboardManager clipboardManager =
                        (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboardManager != null) {
                    clipboardManager.setPrimaryClip(
                            ClipData.newPlainText("Wi-Fiパスワード", wifiConfig.password));
                }
                Toast.makeText(this, "パスワードをコピーしました", Toast.LENGTH_SHORT).show();
            }
            startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
        }
    }

    /**
     * 読み取った連絡先を、連絡先アプリの新規登録画面へ渡す。
     * 保存自体は連絡先アプリ側で行うため、連絡先の権限は不要。
     */
    private void addScannedContact() {
        VCardParser.ContactInfo contactInfo = scannedContactInfo;
        Intent insertIntent = new Intent(
                Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI);
        insertIntent.putExtra(ContactsContract.Intents.Insert.NAME, contactInfo.name);
        if (!contactInfo.phoneNumber.isEmpty()) {
            insertIntent.putExtra(
                    ContactsContract.Intents.Insert.PHONE, contactInfo.phoneNumber);
        }
        if (!contactInfo.emailAddress.isEmpty()) {
            insertIntent.putExtra(
                    ContactsContract.Intents.Insert.EMAIL, contactInfo.emailAddress);
        }
        if (!contactInfo.organization.isEmpty()) {
            insertIntent.putExtra(
                    ContactsContract.Intents.Insert.COMPANY, contactInfo.organization);
        }
        if (!contactInfo.jobTitle.isEmpty()) {
            insertIntent.putExtra(
                    ContactsContract.Intents.Insert.JOB_TITLE, contactInfo.jobTitle);
        }
        if (!contactInfo.postalAddress.isEmpty()) {
            insertIntent.putExtra(
                    ContactsContract.Intents.Insert.POSTAL, contactInfo.postalAddress);
        }
        try {
            startActivity(insertIntent);
        } catch (ActivityNotFoundException exception) {
            Toast.makeText(this, "連絡先アプリがありません", Toast.LENGTH_SHORT).show();
        }
    }

    /** 画像ファイルを選ぶ画面を開く。 */
    private void pickImageFile() {
        Intent pickImageIntent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pickImageIntent.addCategory(Intent.CATEGORY_OPENABLE);
        pickImageIntent.setType("image/*");
        startActivityForResult(pickImageIntent, REQUEST_PICK_IMAGE);
    }

    /** 選ばれた画像ファイルを受け取り、QR コード / バーコードを読む。 */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent resultIntent) {
        super.onActivityResult(requestCode, resultCode, resultIntent);
        if (requestCode != REQUEST_PICK_IMAGE
                || resultCode != RESULT_OK
                || resultIntent == null
                || resultIntent.getData() == null) {
            return;
        }
        Uri imageUri = resultIntent.getData();
        statusTextView.setText("画像を読み取っています");
        // 大きい画像のデコードは時間がかかるため、別スレッドで行う。
        new Thread(() -> {
            String decodedText = decodeImageFile(imageUri);
            resultTextView.post(() -> {
                if (decodedText != null) {
                    onQrDecoded(decodedText);
                } else {
                    statusTextView.setText("画像からQRコード・バーコードを読めませんでした");
                }
            });
        }).start();
    }

    /**
     * 画像ファイルから QR コード / バーコードを読み取る。
     * 大きすぎる画像は長辺 2048 ピクセル程度まで縮小してから読む。
     *
     * @return 読めたテキスト。読めなければ null
     */
    private String decodeImageFile(Uri imageUri) {
        try {
            BitmapFactory.Options boundsOptions = new BitmapFactory.Options();
            boundsOptions.inJustDecodeBounds = true;
            try (InputStream boundsStream = getContentResolver().openInputStream(imageUri)) {
                BitmapFactory.decodeStream(boundsStream, null, boundsOptions);
            }
            int sampleSize = 1;
            while (Math.max(boundsOptions.outWidth, boundsOptions.outHeight)
                    / (sampleSize * 2) >= 1024) {
                sampleSize *= 2;
            }
            BitmapFactory.Options decodeOptions = new BitmapFactory.Options();
            decodeOptions.inSampleSize = sampleSize;
            Bitmap imageBitmap;
            try (InputStream imageStream = getContentResolver().openInputStream(imageUri)) {
                imageBitmap = BitmapFactory.decodeStream(imageStream, null, decodeOptions);
            }
            if (imageBitmap == null) {
                return null;
            }
            int imageWidth = imageBitmap.getWidth();
            int imageHeight = imageBitmap.getHeight();
            int[] pixels = new int[imageWidth * imageHeight];
            imageBitmap.getPixels(pixels, 0, imageWidth, 0, 0, imageWidth, imageHeight);
            imageBitmap.recycle();
            return QrScanner.decodeLuminanceSource(
                    new RGBLuminanceSource(imageWidth, imageHeight, pixels));
        } catch (IOException exception) {
            return null;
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
        scannedWifiConfig = null;
        scannedContactInfo = null;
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
