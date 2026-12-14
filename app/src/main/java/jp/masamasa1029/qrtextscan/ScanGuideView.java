package jp.masamasa1029.qrtextscan;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/**
 * カメラプレビューの上に重ねる、読み取り枠のガイド表示。
 *
 * <p>画面中央に四隅だけの枠を描く。実際の読み取り範囲は
 * QrScanner が映像の中央部分を切り取って判定するため、
 * 枠は「ここに入れてね」という目安として使う。</p>
 */
public class ScanGuideView extends View {

    /** 枠の辺の長さは、画面の短い方の辺のこの割合にする。 */
    private static final float GUIDE_SIZE_RATIO = 0.7f;

    /** 四隅の線の長さは、枠の辺のこの割合にする。 */
    private static final float CORNER_LENGTH_RATIO = 0.18f;

    private final Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public ScanGuideView(Context context, AttributeSet attributes) {
        super(context, attributes);
        guidePaint.setColor(Color.rgb(0x4C, 0xAF, 0x50));
        guidePaint.setStyle(Paint.Style.STROKE);
        guidePaint.setStrokeWidth(6f * getResources().getDisplayMetrics().density);
        guidePaint.setStrokeCap(Paint.Cap.ROUND);
        // ガイドは表示だけなので、タッチは受け付けない。
        setClickable(false);
        setFocusable(false);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float guideSize = Math.min(getWidth(), getHeight()) * GUIDE_SIZE_RATIO;
        float left = (getWidth() - guideSize) / 2f;
        float top = (getHeight() - guideSize) / 2f;
        float right = left + guideSize;
        float bottom = top + guideSize;
        float cornerLength = guideSize * CORNER_LENGTH_RATIO;

        // 左上の角
        canvas.drawLine(left, top + cornerLength, left, top, guidePaint);
        canvas.drawLine(left, top, left + cornerLength, top, guidePaint);
        // 右上の角
        canvas.drawLine(right - cornerLength, top, right, top, guidePaint);
        canvas.drawLine(right, top, right, top + cornerLength, guidePaint);
        // 左下の角
        canvas.drawLine(left, bottom - cornerLength, left, bottom, guidePaint);
        canvas.drawLine(left, bottom, left + cornerLength, bottom, guidePaint);
        // 右下の角
        canvas.drawLine(right - cornerLength, bottom, right, bottom, guidePaint);
        canvas.drawLine(right, bottom - cornerLength, right, bottom, guidePaint);
    }
}
