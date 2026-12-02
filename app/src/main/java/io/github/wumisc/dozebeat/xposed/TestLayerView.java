package io.github.wumisc.dozebeat.xposed;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;

/**
 * M0 测试层：一条 1dp（默认 1px）测试线，颜色与开关来自热重载配置。
 *
 * 刻意保持最小侵入：
 *  - 不可点击 / 不可聚焦 / 不进无障碍树，不拦截任何触摸；
 *  - 只画一条线，无动画、无 Choreographer 回调，不唤醒 GPU 管线；
 *  - 作为宿主窗口的子 View 存在，宿主窗口消失时随之消失。
 */
final class TestLayerView extends View {

    static final String TAG_MARK = "dozebeat_layer";

    TestLayerView(Context context) {
        super(context);
        setTag(TAG_MARK);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    private int layerColor = ProbeConfig.color();

    void setLayerColor(int color) {
        this.layerColor = color;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(layerColor != 0 ? layerColor : ProbeConfig.color());
    }
}