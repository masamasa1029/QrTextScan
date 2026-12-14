package jp.masamasa1029.qrtextscan;

import java.util.Locale;

/**
 * 連絡先 QR コード (vCard / MECARD) の文字列を解析する。
 *
 * <p>用語ガイド:</p>
 * <ul>
 *   <li>vCard: 連絡先情報の標準形式。{@code BEGIN:VCARD} で始まり、
 *       {@code FN:名前} {@code TEL:電話番号} のような行が並ぶ。</li>
 *   <li>MECARD: 日本の携帯電話で使われてきた簡易形式。
 *       {@code MECARD:N:名前;TEL:電話番号;;} のような1行形式。</li>
 * </ul>
 *
 * <p>Android のクラスに依存しない純粋な解析だけを行うため、
 * JVM 上でもテストできる。電話番号やメールアドレスが複数ある場合は
 * 最初の1つだけを使う (連絡先アプリ側で追加できるため)。</p>
 */
public class VCardParser {

    /** 解析結果。無い項目は空文字。 */
    public static class ContactInfo {
        public final String name;
        public final String phoneNumber;
        public final String emailAddress;
        public final String organization;
        public final String jobTitle;
        public final String postalAddress;
        public final String url;

        ContactInfo(String name, String phoneNumber, String emailAddress,
                    String organization, String jobTitle, String postalAddress, String url) {
            this.name = name;
            this.phoneNumber = phoneNumber;
            this.emailAddress = emailAddress;
            this.organization = organization;
            this.jobTitle = jobTitle;
            this.postalAddress = postalAddress;
            this.url = url;
        }
    }

    /** テキストが連絡先 QR コードの形式かどうか。 */
    public static boolean isContactQrText(String text) {
        if (text == null) {
            return false;
        }
        String trimmedText = text.trim();
        return trimmedText.regionMatches(true, 0, "BEGIN:VCARD", 0, 11)
                || trimmedText.regionMatches(true, 0, "MECARD:", 0, 7);
    }

    /**
     * 連絡先 QR コードの文字列を解析する。
     *
     * @return 解析結果。連絡先形式でない、または名前が無い場合は null
     */
    public static ContactInfo parse(String text) {
        if (!isContactQrText(text)) {
            return null;
        }
        String trimmedText = text.trim();
        if (trimmedText.regionMatches(true, 0, "MECARD:", 0, 7)) {
            return parseMecard(trimmedText.substring(7));
        }
        return parseVCard(trimmedText);
    }

    /** vCard 形式 (複数行) を解析する。 */
    private static ContactInfo parseVCard(String text) {
        String name = "";
        String structuredName = "";
        String phoneNumber = "";
        String emailAddress = "";
        String organization = "";
        String jobTitle = "";
        String postalAddress = "";
        String url = "";

        // 行の折り返し (次の行が空白で始まる) を戻してから1行ずつ読む。
        String unfoldedText = text.replace("\r\n ", "").replace("\n ", "")
                .replace("\r\n\t", "").replace("\n\t", "");
        for (String line : unfoldedText.split("\r\n|\n|\r")) {
            int colonIndex = line.indexOf(':');
            if (colonIndex < 0) {
                continue;
            }
            // キー部分には TEL;TYPE=CELL のようなパラメータが付くことがある。
            String key = line.substring(0, colonIndex).split(";")[0]
                    .trim().toUpperCase(Locale.US);
            String value = unescapeVCardValue(line.substring(colonIndex + 1).trim());
            switch (key) {
                case "FN":
                    name = value;
                    break;
                case "N":
                    structuredName = value;
                    break;
                case "TEL":
                    if (phoneNumber.isEmpty()) {
                        phoneNumber = value;
                    }
                    break;
                case "EMAIL":
                    if (emailAddress.isEmpty()) {
                        emailAddress = value;
                    }
                    break;
                case "ORG":
                    organization = value.replace(";", " ");
                    break;
                case "TITLE":
                    jobTitle = value;
                    break;
                case "ADR":
                    // ADR は「私書箱;建物;番地;市区町村;都道府県;郵便番号;国」の並び。
                    postalAddress = joinNonEmptyParts(value.split(";", -1));
                    break;
                case "URL":
                    if (url.isEmpty()) {
                        url = value;
                    }
                    break;
                default:
                    break;
            }
        }

        if (name.isEmpty() && !structuredName.isEmpty()) {
            // N は「姓;名;ミドルネーム;敬称;接尾辞」の並び。
            String[] nameParts = structuredName.split(";", -1);
            String familyName = nameParts[0].trim();
            String givenName = (nameParts.length > 1) ? nameParts[1].trim() : "";
            name = (familyName + " " + givenName).trim();
        }
        if (name.isEmpty()) {
            return null;
        }
        return new ContactInfo(name, phoneNumber, emailAddress,
                organization, jobTitle, postalAddress, url);
    }

    /** MECARD 形式 (1行、「キー:値;」の並び) を解析する。 */
    private static ContactInfo parseMecard(String body) {
        String name = "";
        String phoneNumber = "";
        String emailAddress = "";
        String organization = "";
        String postalAddress = "";
        String url = "";

        int index = 0;
        while (index < body.length()) {
            int colonIndex = body.indexOf(':', index);
            if (colonIndex < 0) {
                break;
            }
            String key = body.substring(index, colonIndex).trim().toUpperCase(Locale.US);
            index = colonIndex + 1;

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
            String value = valueBuilder.toString().trim();

            switch (key) {
                case "N":
                    // MECARD の名前は「姓,名」の形式が多い。
                    name = value.replace(",", " ").trim();
                    break;
                case "TEL":
                    if (phoneNumber.isEmpty()) {
                        phoneNumber = value;
                    }
                    break;
                case "EMAIL":
                    if (emailAddress.isEmpty()) {
                        emailAddress = value;
                    }
                    break;
                case "ORG":
                    organization = value;
                    break;
                case "ADR":
                    postalAddress = value;
                    break;
                case "URL":
                    if (url.isEmpty()) {
                        url = value;
                    }
                    break;
                default:
                    break;
            }
        }

        if (name.isEmpty()) {
            return null;
        }
        return new ContactInfo(name, phoneNumber, emailAddress,
                organization, "", postalAddress, url);
    }

    /** vCard の値のエスケープ (\n や \, など) を戻す。 */
    private static String unescapeVCardValue(String value) {
        StringBuilder resultBuilder = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char currentChar = value.charAt(i);
            if (currentChar == '\\' && i + 1 < value.length()) {
                char nextChar = value.charAt(i + 1);
                if (nextChar == 'n' || nextChar == 'N') {
                    resultBuilder.append('\n');
                } else {
                    resultBuilder.append(nextChar);
                }
                i++;
            } else {
                resultBuilder.append(currentChar);
            }
        }
        return resultBuilder.toString();
    }

    /** 空でない部分だけを空白でつなぐ。 */
    private static String joinNonEmptyParts(String[] parts) {
        StringBuilder resultBuilder = new StringBuilder();
        for (String part : parts) {
            String trimmedPart = part.trim();
            if (!trimmedPart.isEmpty()) {
                if (resultBuilder.length() > 0) {
                    resultBuilder.append(' ');
                }
                resultBuilder.append(trimmedPart);
            }
        }
        return resultBuilder.toString();
    }
}
