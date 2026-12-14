package jp.masamasa1029.qrtextscan;

import android.content.Context;
import android.util.AttributeSet;
import android.view.TextureView;

/**
 * 指定した縦横比を保って表示される TextureView。
 *
 * <p>カメラのプレビュー映像は縦横比が決まっているため、そのまま
 * 画面いっぱいに伸ばすと映像が歪んでしまう。この View は
 * setAspectRatio() で渡された比率に合わせて自分の大きさを決め、
 * 映像が歪まないようにする。</p>
 */
public class AspectRatioTextureView extends TextureView {

    /** 横 / 縦 の比率。0 のときは比率を固定しない。 */
    private double aspectRatio = 0.0;

    public AspectRatioTextureView(Context context, AttributeSet attributes) {
        super(context, attributes);
    }

    /**
     * 縦横比を設定する。
     *
     * @param widthRatio  横の比率 (例: 縦向きプレビューなら 9)
     * @param heightRatio 縦の比率 (例: 縦向きプレビューなら 16)
     */
    public void setAspectRatio(int widthRatio, int heightRatio) {
        if (widthRatio <= 0 || heightRatio <= 0) {
            throw new IllegalArgumentException("比率は正の数で指定してください");
        }
        double newAspectRatio = (double) widthRatio / heightRatio;
        if (aspectRatio != newAspectRatio) {
            aspectRatio = newAspectRatio;
            requestLayout();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int width = getMeasuredWidth();
        int height = getMeasuredHeight();
        if (aspectRatio == 0.0 || width == 0 || height == 0) {
            return;
        }
        // 与えられた大きさの中に、比率を保ったまま収まる最大の大きさにする。
        if (width < height * aspectRatio) {
            height = (int) (width / aspectRatio);
        } else {
            width = (int) (height * aspectRatio);
        }
        setMeasuredDimension(width, height);
    }
}
