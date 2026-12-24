# QRコード読み取り (QrTextScan) v1.3.1

QR コードを読み取るだけの、最小の Android アプリ。
広告なし、ネットワーク通信なし。権限はカメラだけ。

- パッケージ名: `jp.masamasa1029.qrtextscan`
- 言語: Java のみ (Kotlin 不使用)
- minSdk 28 (Android 9)、targetSdk / compileSdk 35 (Android 15)
- 依存: ZXing core 3.5.3 のみ (AppCompat / CameraX / ML Kit 不使用。
  カメラは Android 標準の Camera2 API で直接制御)

## 使い方

1. アプリを開き、カメラ権限を許可する。
2. QR コードを枠の中に入れると自動で読み取り、音が鳴って結果が
   表示されます。
3. 結果に対して次の操作ができます。
   - 「開く」: URL などの開ける形式のときだけ有効。ブラウザ等が開く
   - 「コピー」: クリップボードへコピー
   - 「テキストを共有」: 他のアプリへテキストを送る
   - 「もう一度読み取る」: 結果を消して読み取りに戻る
   - Wi-Fi 接続用 QR コードの場合は「開く」が「Wi-Fiに接続」になり、
     システムの接続確認画面が出ます (Android 11 以降。Android 10 では
     通知での許可、Android 9 ではパスワードをコピーして設定画面を開く
     ところまで。WEP 形式は非対応)
4. 「ライトを点ける」でトーチライトを点灯できます (対応端末のみ)。
5. 「画像から読み取る」で、スクショなどの画像ファイルの中の
   QR コード / バーコードも読めます。
6. クイック設定パネルの編集画面から「QR読み取り」タイルを追加すると、
   タイルのタップで直接起動できます。

対応形式は QR コード (白黒反転したものも可) と、JAN/EAN・UPC・
Code128・Code39・ITF・Codabar のバーコードです。連絡先 QR コード
(vCard / MECARD) の場合は「連絡先に追加」ボタンが出ます。
履歴は保存されません。

## インストール手順

APK は [Releases](https://github.com/masamasa1029/QrTextScan/releases) から
ダウンロードできます。固定の署名鍵で署名されているため、更新インストール
できます。Play ストア経由ではないので、サイドロードで入れます。

1. Releases から `QrTextScan_v1.3.1.apk` をダウンロードして端末にコピーする。
2. 端末で APK を開いてインストールする。
   初回は「不明なアプリのインストール」を許可する必要がある。

## 注意事項

- Releases の APK は作者の固定鍵で署名されています。Play ストア経由の
  配布ではないため、インストール時に警告が出る場合があります。
  自分でビルドして配布する場合は、自分の署名鍵を使ってください
  (署名が違う APK は更新インストールできません)。
- カメラ権限を拒否すると読み取れません。その場合は画面の
  「設定を開く」から許可してください。

## ビルド方法

### GitHub Actions (手動実行)

GitHub のリポジトリページで Actions タブ →「Build APK」→
「Run workflow」から、任意のタイミングでビルドできます
(push では自動実行しません)。成果物は GitHub Releases の
`v<バージョン>` に APK が直接添付されます (Actions の Artifacts は
仕様上かならず zip になるため使っていません)。同じバージョンで
再実行した場合は、既存リリースの APK が上書きされます。

### ローカル

通常の環境では Gradle でビルドできます。

```sh
cd QrTextScan
./gradlew assembleDebug
# 成果物: app/build/outputs/apk/debug/app-debug.apk
```

Java の HTTP クライアントがプロキシ経由で依存を取得できない環境では、
Android SDK のツールだけで作る代替スクリプトが
あります。ZXing core の jar を curl で取得し、SHA-1 を照合してから
aapt2 / javac / d8 / zipalign / apksigner で組み立てます。

```sh
cd QrTextScan
./build-manual.sh
# 成果物: QrTextScan_v<バージョン>.apk (固定鍵があればそれで、無ければ debug 鍵で署名)
```

ビルド環境: OpenJDK 17、Gradle 8.11、
Android Gradle Plugin 8.7.2、Android SDK (platforms;android-35、
build-tools;35.0.0)。

## 検証について

- 代替スクリプトでのビルド + `apksigner verify` +
  `aapt2 dump badging` / `dump permissions` (カメラ権限のみ) まで確認。
- 回転処理と「開く」判定は JVM 上でテスト済み: 生成した QR 画像を
  90/180/270 度回転させても読み戻せること、URL・tel: は開ける判定に、
  通常テキストと Wi-Fi 形式は開けない判定になることを確認。
- Wi-Fi / 連絡先の解析、白黒反転 QR、JAN バーコードの読み取りも
  JVM 上でテスト済み。
- 実機確認済み (2026-12-15): テストシートの6種 (URL、日本語、
  白黒反転、JANバーコード、連絡先vCard、Wi-Fiダミー) がすべて
  カメラで読み取れることを実機で確認。
- クイック設定タイルも実機確認済み (2026-12-15): タイルへの追加と
  タップでの起動を実機で確認。

## ソース構成

| ファイル | 役割 |
| --- | --- |
| `app/src/main/AndroidManifest.xml` | 唯一の Activity の宣言。権限はカメラのみ |
| `app/src/main/java/jp/masamasa1029/qrtextscan/MainActivity.java` | 権限確認、結果表示、開く/コピー/共有/再読み取り |
| `app/src/main/java/jp/masamasa1029/qrtextscan/QrScanner.java` | Camera2 での撮影と ZXing での読み取り |
| `app/src/main/java/jp/masamasa1029/qrtextscan/AspectRatioTextureView.java` | 縦横比を保つプレビュー表示 |
| `app/src/main/java/jp/masamasa1029/qrtextscan/ScanGuideView.java` | 読み取り枠のガイド表示 |
| `app/src/main/java/jp/masamasa1029/qrtextscan/WifiQrParser.java` | Wi-Fi QR コード文字列の解析 |
| `app/src/main/java/jp/masamasa1029/qrtextscan/VCardParser.java` | 連絡先 QR コード (vCard / MECARD) の解析 |
| `app/src/main/res/layout/activity_main.xml` | プレビュー・結果・ボタンのレイアウト |
| `app/src/main/res/drawable/ic_launcher_*.xml` | 読み取り枠と QR 模様のベクターアイコン (PNG 不使用) |
| `build-manual.sh` | Gradle を使わない代替ビルドスクリプト |
| `.github/workflows/build.yml` | GitHub Actions の手動ビルド (workflow_dispatch) |

## ライセンス

このアプリは MIT License です。詳細は [LICENSE](LICENSE) を参照してください。
ZXing は Apache License 2.0 です。
https://github.com/zxing/zxing
