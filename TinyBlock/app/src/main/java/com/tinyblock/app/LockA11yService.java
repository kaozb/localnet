package com.tinyblock.app;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

/**
 * 无障碍服务载体：为「全覆盖」锁屏提供 TYPE_ACCESSIBILITY_OVERLAY 层级的黑窗。
 * <p>
 * 为什么不用普通悬浮窗压层：TYPE_APPLICATION_OVERLAY 之间只按添加先后排序，
 * 对方重新挂窗就能反压回来，不可靠。无障碍覆盖层的窗口层级固定高于
 * 所有应用悬浮窗（含画中画小窗），黑窗挂上即稳在最上层，无需赌添加顺序。
 * <p>
 * 为什么不用真息屏（GLOBAL_ACTION_LOCK_SCREEN）：用户要边锁屏边让应用继续播放，
 * 而应用靠 SCREEN_OFF 广播判断锁屏——真息屏等价按电源键，该停播的照样停。
 * 屏幕必须保持点亮，省电只能靠纯黑 + 最低背光（AMOLED 黑像素不发光，接近息屏）。
 * <p>
 * 服务不消费任何事件，只为拿覆盖窗口的挂窗资格；未启用时锁屏回退标准黑屏。
 */
public class LockA11yService extends AccessibilityService {

    private static LockA11yService instance;
    private static View cover;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        hideCover();
        instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    /** 黑窗能否挂出：服务在跑即可（启用期间由系统保活） */
    public static boolean ready() {
        return instance != null;
    }

    /** 全屏纯黑覆盖窗，层级高于所有应用悬浮窗；重复调用无效果 */
    static void showCover() {
        LockA11yService s = instance;
        if (s == null || cover != null) return;
        View v = new View(s);
        v.setBackgroundColor(Color.BLACK);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.OPAQUE);
        WindowManager wm = (WindowManager) s.getSystemService(WINDOW_SERVICE);
        if (wm == null) return;
        try {
            wm.addView(v, lp);
            cover = v;
        } catch (Exception ignored) {
            // 挂窗失败退化为标准黑屏，不拦锁屏本身
        }
    }

    static void hideCover() {
        LockA11yService s = instance;
        View v = cover;
        cover = null;
        if (s == null || v == null) return;
        WindowManager wm = (WindowManager) s.getSystemService(WINDOW_SERVICE);
        try {
            if (wm != null) wm.removeView(v);
        } catch (Exception ignored) {
        }
    }
}
