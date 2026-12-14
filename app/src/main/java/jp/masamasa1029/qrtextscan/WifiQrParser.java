package jp.masamasa1029.qrtextscan;

/**
 * Wi-Fi 接続用 QR コードの文字列を解析する。
 *
 * <p>Wi-Fi QR コードの形式は次のような文字列になっている。</p>
 * <pre>WIFI:T:WPA;S:ネットワーク名;P:パスワード;H:true;;</pre>
 * <ul>
 *   <li>T: セキュリティ方式 (WPA / WPA3 / WEP / nopass など)</li>
 *   <li>S: SSID (ネットワーク名)</li>
 *   <li>P: パスワード</li>
 *   <li>H: 非公開ネットワークなら true</li>
 * </ul>
 * <p>値の中の {@code \} {@code ;} {@code ,} {@code :} {@code "} は
 * バックスラッシュでエスケープされる決まりなので、それも戻す。</p>
 *
 * <p>Android のクラスに依存しない純粋な解析だけを行うため、
 * JVM 上でもテストできる。</p>
 */
public class WifiQrParser {

    /** 解析結果。 */
    public static class WifiConfig {
        public final String ssid;
        public final String password;
        /** セキュリティ方式 (大文字)。例: WPA、WPA3、WEP、NOPASS */
        public final String securityType;
        public final boolean hiddenSsid;

        WifiConfig(String ssid, String password, String securityType, boolean hiddenSsid) {
            this.ssid = ssid;
            this.password = password;
            this.securityType = securityType;
            this.hiddenSsid = hiddenSsid;
        }

        /** パスワードなしのネットワークかどうか。 */
        public boolean isOpenNetwork() {
            return securityType.isEmpty()
                    || securityType.equals("NOPASS")
                    || password.isEmpty();
        }
    }

    /** テキストが Wi-Fi QR コードの形式かどうか。 */
    public static boolean isWifiQrText(String text) {
        return text != null && text.regionMatches(true, 0, "WIFI:", 0, 5);
    }

    /**
     * Wi-Fi QR コードの文字列を解析する。
     *
     * @return 解析結果。Wi-Fi 形式でない、または SSID が無い場合は null
     */
    public static WifiConfig parse(String text) {
        if (!isWifiQrText(text)) {
            return null;
        }
        String body = text.substring(5);
        String ssid = null;
        String password = "";
        String securityType = "";
        boolean hiddenSsid = false;

        // 「キー:値;」の並びを、エスケープを考慮しながら読み進める。
        int index = 0;
        while (index < body.length()) {
            // キーはコロンまで (通常は1文字)。
            int colonIndex = body.indexOf(':', index);
            if (colonIndex < 0) {
                break;
            }
            String key = body.substring(index, colonIndex).trim().toUpperCase();
            index = colonIndex + 1;

            // 値はエスケープされていないセミコロンまで。
            StringBuilder valueBuilder = new StringBuilder();
            while (index < body.length()) {
                char currentChar = body.charAt(index);
                if (currentChar == '\\' && index + 1 < body.length()) {
                    valueBuilder.append(body.charAt(index + 1));
                    index += 2;
                } else if (currentChar == ';') {
                    index++;
                    break;
                } else {
                    valueBuilder.append(currentChar);
                    index++;
                }
            }
            String value = valueBuilder.toString();

            switch (key) {
                case "S":
                    ssid = value;
                    break;
                case "P":
                    password = value;
                    break;
                case "T":
                    securityType = value.trim().toUpperCase();
                    break;
                case "H":
                    hiddenSsid = value.equalsIgnoreCase("true");
                    break;
                default:
                    // 知らないキーは読み飛ばす。
                    break;
            }
        }

        if (ssid == null || ssid.isEmpty()) {
            return null;
        }
        return new WifiConfig(ssid, password, securityType, hiddenSsid);
    }
}
