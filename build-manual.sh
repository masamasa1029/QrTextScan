#!/bin/sh
# Gradle を使わず、Android SDK のツールだけで APK を作るスクリプト。
#
# 通常は ./gradlew assembleDebug でビルドできる。このスクリプトは、
# Java の HTTP クライアントがプロキシ経由で依存を取得できない環境
# (みおの VM など) 向けの代替手段。依存は ZXing core の jar 1つだけ
# なので、curl で取得して SHA-1 を照合してから使う。
#
# 用語ガイド:
# - aapt2: リソース (レイアウトや文字列) とマニフェストを APK 用に
#   コンパイル・リンクする SDK ツール。R.java もここで生成される。
# - d8: Java の .class ファイルを Android 用の classes.dex に変換する
#   ツール (デシュガー = 新しい Java 構文の互換変換も行う)。
# - zipalign: APK 内のファイル配置を揃えて読み込みを速くするツール。
# - apksigner: APK に署名するツール。ここでは debug 署名を使う。
#
# 前提:
# - Android SDK (platforms;android-35、build-tools;35.0.0) が
#   $ANDROID_HOME (既定 ~/Android/sdk) にあること。
# - JDK 17 が JAVA_HOME か ~/tools/jdk17 か PATH のどれかで使えること。
# - curl と zip コマンドがあること。
#
# 成果物: QrTextScan_v<バージョン>.apk (プロジェクト直下、debug 署名)

set -eu

# --- 設定 (app/build.gradle と揃えること) ---
version_name="1.3.1"
version_code="5"
min_sdk_version="28"
target_sdk_version="35"
zxing_version="3.5.3"
# Maven Central に載っている core-3.5.3.jar の SHA-1
zxing_jar_sha1="ca1349214a356cd7958651b2d5a0e1f3811a9c4b"

project_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
android_home="${ANDROID_HOME:-$HOME/Android/sdk}"
build_tools_dir="$android_home/build-tools/35.0.0"
android_jar="$android_home/platforms/android-35/android.jar"
work_dir="$project_dir/build/manual"
output_apk="$project_dir/QrTextScan_v${version_name}.apk"

# --- JDK の場所を決める ---
if [ -n "${JAVA_HOME:-}" ]; then
    java_bin_dir="$JAVA_HOME/bin"
elif [ -x "$HOME/tools/jdk17/bin/javac" ]; then
    java_bin_dir="$HOME/tools/jdk17/bin"
else
    java_bin_dir=""
fi
javac_command="${java_bin_dir:+$java_bin_dir/}javac"
keytool_command="${java_bin_dir:+$java_bin_dir/}keytool"
# apksigner と d8 は Java で動くので、JAVA_HOME と PATH も合わせておく
# (d8 の起動スクリプトは PATH 上の java を直接呼ぶ)
if [ -n "$java_bin_dir" ]; then
    JAVA_HOME=$(dirname -- "$java_bin_dir")
    export JAVA_HOME
    PATH="$java_bin_dir:$PATH"
    export PATH
fi

mkdir -p "$work_dir/gen" "$work_dir/classes" "$work_dir/dex"

# --- ZXing core の jar を取得して照合する ---
zxing_jar="$work_dir/core-${zxing_version}.jar"
if [ ! -f "$zxing_jar" ]; then
    echo "ZXing core ${zxing_version} を取得しています..."
    curl -fL --max-time 300 -o "$zxing_jar" \
        "https://repo1.maven.org/maven2/com/google/zxing/core/${zxing_version}/core-${zxing_version}.jar"
fi
echo "${zxing_jar_sha1}  ${zxing_jar}" | sha1sum -c -

# --- リソースをコンパイルして APK の骨格を作る (R.java も生成) ---
# ソースのマニフェストには package 属性が無い (Gradle ビルドでは
# app/build.gradle の namespace から AGP が補うため)。aapt2 を直接
# 使う場合は必須なので、一時コピーにだけ package 属性を足す。
sed 's|<manifest |<manifest package="jp.masamasa1029.qrtextscan" |' \
    "$project_dir/app/src/main/AndroidManifest.xml" \
    > "$work_dir/AndroidManifest.xml"
"$build_tools_dir/aapt2" compile \
    --dir "$project_dir/app/src/main/res" \
    -o "$work_dir/compiled-resources.zip"
"$build_tools_dir/aapt2" link \
    -o "$work_dir/unsigned.apk" \
    -I "$android_jar" \
    --manifest "$work_dir/AndroidManifest.xml" \
    --java "$work_dir/gen" \
    --min-sdk-version "$min_sdk_version" \
    --target-sdk-version "$target_sdk_version" \
    --version-code "$version_code" \
    --version-name "$version_name" \
    "$work_dir/compiled-resources.zip"

# --- Java ソースをコンパイルする ---
# target 17 では -bootclasspath が使えないため、android.jar は
# 通常の classpath に入れる (Gradle/AGP ビルドでも同じ方式)。
# その代わり、Android に無い Java API を使ってもコンパイルは
# 通ってしまうので、使う API は Android 標準のものに限ること。
"$javac_command" \
    -encoding UTF-8 \
    -source 17 -target 17 \
    -classpath "$android_jar:$zxing_jar" \
    -d "$work_dir/classes" \
    "$work_dir/gen/jp/masamasa1029/qrtextscan/R.java" \
    "$project_dir/app/src/main/java/jp/masamasa1029/qrtextscan/MainActivity.java" \
    "$project_dir/app/src/main/java/jp/masamasa1029/qrtextscan/QrScanner.java" \
    "$project_dir/app/src/main/java/jp/masamasa1029/qrtextscan/AspectRatioTextureView.java" \
    "$project_dir/app/src/main/java/jp/masamasa1029/qrtextscan/ScanGuideView.java" \
    "$project_dir/app/src/main/java/jp/masamasa1029/qrtextscan/WifiQrParser.java" \
    "$project_dir/app/src/main/java/jp/masamasa1029/qrtextscan/VCardParser.java"

# --- .class と ZXing を classes.dex に変換する ---
# shellcheck disable=SC2046
"$build_tools_dir/d8" \
    --lib "$android_jar" \
    --min-api "$min_sdk_version" \
    --output "$work_dir/dex" \
    $(find "$work_dir/classes" -name '*.class') \
    "$zxing_jar"

# --- classes.dex を APK に入れて、配置を揃える ---
cp "$work_dir/unsigned.apk" "$work_dir/with-dex.apk"
(cd "$work_dir/dex" && zip -q "$work_dir/with-dex.apk" classes.dex)
"$build_tools_dir/zipalign" -p -f 4 \
    "$work_dir/with-dex.apk" "$work_dir/aligned.apk"

# --- 署名する ---
# 固定の署名鍵 (~/workspace/signing/) があればそれを使う。
# GitHub Actions 側も Secrets 経由で同じ鍵を使うので、どちらの
# 経路でビルドした APK でも更新インストールできる。
# 鍵が無い環境では標準の debug 鍵を作って署名する。
fixed_keystore="$HOME/workspace/signing/masamasa1029.jks"
fixed_keystore_password_file="$HOME/workspace/signing/keystore-password.txt"
if [ -f "$fixed_keystore" ] && [ -f "$fixed_keystore_password_file" ]; then
    "$build_tools_dir/apksigner" sign \
        --ks "$fixed_keystore" \
        --ks-key-alias masamasa1029 \
        --ks-pass "file:$fixed_keystore_password_file" \
        --key-pass "file:$fixed_keystore_password_file" \
        --out "$output_apk" \
        "$work_dir/aligned.apk"
else
    debug_keystore="$HOME/.android/debug.keystore"
    if [ ! -f "$debug_keystore" ]; then
        mkdir -p "$HOME/.android"
        "$keytool_command" -genkeypair \
            -keystore "$debug_keystore" \
            -storepass android -keypass android \
            -alias androiddebugkey \
            -dname "CN=Android Debug,O=Android,C=US" \
            -keyalg RSA -keysize 2048 -validity 10000
    fi
    "$build_tools_dir/apksigner" sign \
        --ks "$debug_keystore" \
        --ks-pass pass:android --key-pass pass:android \
        --out "$output_apk" \
        "$work_dir/aligned.apk"
fi

# --- 署名と中身を確認する ---
"$build_tools_dir/apksigner" verify --verbose "$output_apk"
"$build_tools_dir/aapt2" dump badging "$output_apk" | head -5
echo "完成: $output_apk"
