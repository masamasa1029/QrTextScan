package jp.masamasa1029.qrtextscan;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * クイック設定パネルのタイルからアプリを起動するためのサービス。
 *
 * 用語ガイド:
 *   クイック設定タイル : 画面上部から引き出すパネルに並ぶ丸いボタン。
 *                        アプリが TileService を宣言すると、ユーザーが
 *                        編集画面から追加できるようになる。
 *   PendingIntent      : 「あとでこの Intent を実行してよい」という
 *                        実行予約。Android 14 以降、タイルから画面を
 *                        開くときは Intent を直接渡すのではなく、
 *                        PendingIntent で渡す決まりになっている。
 *
 * このタイルはオン/オフの切り替えではなく「タップで起動」専用なので、
 * 状態は常に非アクティブ (STATE_INACTIVE) のままにする。
 */
public class QrTileService extends TileService {

    /**
     * タイルがパネルに表示され始めたときに呼ばれる。
     * 起動専用タイルとして、状態とラベルを整えておく。
     */
    @Override
    public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile == null) {
            return;
        }
        tile.setState(Tile.STATE_INACTIVE);
        tile.setLabel(getString(R.string.tile_label));
        tile.updateTile();
    }

    /**
     * タイルがタップされたときに呼ばれる。
     * クイック設定パネルを閉じながらメイン画面を開く。
     */
    @Override
    public void onClick() {
        super.onClick();
        Intent launchIntent = new Intent(this, MainActivity.class);
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Android 14 以降は PendingIntent 版を使う決まり。
            PendingIntent pendingIntent = PendingIntent.getActivity(
                    this, 0, launchIntent,
                    PendingIntent.FLAG_IMMUTABLE
                            | PendingIntent.FLAG_UPDATE_CURRENT);
            startActivityAndCollapse(pendingIntent);
        } else {
            // Android 13 以前は Intent 版で開く。
            startActivityAndCollapse(launchIntent);
        }
    }
}
