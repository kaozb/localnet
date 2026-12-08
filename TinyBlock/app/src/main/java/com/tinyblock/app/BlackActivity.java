package com.tinyblock.app;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * 模拟锁屏：全屏纯黑 Activity。
 * <p>
 * 必须用 Activity 而不是悬浮窗：TYPE_APPLICATION_OVERLAY 层级低于状态栏，
 * 遮罩盖不住状态栏的时钟与电量；只有 Activity 窗口才能收起系统栏。
 * 启动它依赖「显示在其他应用上层」权限——持有该权限的应用可从后台启动 Activity，
 * 所以在别的应用里点悬浮球也能进入黑屏。
 * <p>
 * 遮盖视频小窗：画中画窗口的层级高于普通 Activity 但低于「全屏型窗口」。
 * 锁屏期间窗口挂 FLAG_FULLSCREEN（锁死全屏、无视子窗口占用的 inset），cutout 用
 * shortEdges 让窗口铺满整屏（含刘海），画中画小窗就盖不到遮罩之上——两个 flag 都
 * 只能窗口创建前设置，在主题里配置（windowFullscreen + values-v28 的 shortEdges）。
 * <p>
 * 解锁无屏幕内按钮，三种手势等价：上滑主体（应用内直接接管，主体跟手上滑退出）、
 * 下拉通知栏到底、底部上滑手势。后两路让窗口失去焦点，在 onWindowFocusChanged(false)
 * 汇合，另挂系统栏可见回调兜底；轻微下拉不抢焦点、松手自动收回，不会误触。
 * <p>
 * 窗口是半透明的（主题 windowIsTranslucent），黑底由根视图铺满：上滑时根视图跟着
 * 手指移走，露出的就是锁屏前的界面，主体和状态栏同一时间过渡，不会出现主体先消失、
 * 通知栏随后才补上的错位。
 * <p>
 * 启动静默期：onCreate 到沉浸标记生效之间系统会回调一次「无栏可见」，
 * 窗口焦点在启动转场时也会 true→false 抖动——两路信号在头几百毫秒必然
 * 各误触发一次，黑屏刚点开就自己退出（暗一下又亮）。故启动后 800ms 内
 * 解锁信号一律忽略。
 */
public class BlackActivity extends Activity {

    private static final long OUT_MS = 180;

    /** 解锁信号的生效时刻（onCreate 起算），之前的信号是启动过渡的抖动 */
    private long armedAt;
    /** 解锁只执行一次：多路手势/焦点信号可能同时到达 */
    private boolean unlocking;

    private FrameLayout blackRoot;
    private float screenH;

    private float touchDownY;
    private long touchDownAt;
    private boolean swiping;
    /** 拖动中已经主动放回系统栏，取消手势要重新收起 */
    private boolean barsShown;
    /** 自己改系统栏可见性后的一小段静默期，避免把回调误当成解锁信号 */
    private long muteBarUntil;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // 背光压到最低省电（AMOLED 纯黑像素不发光），窗口销毁自动恢复
        WindowManager.LayoutParams lp = w.getAttributes();
        lp.screenBrightness = 0.01f;
        // 铺满刘海区由主题的 windowLayoutInDisplayCutoutMode=shortEdges 负责
        // （values-v28，该属性 API 28+），代码里不重复设置
        w.setAttributes(lp);
        if (Build.VERSION.SDK_INT >= 30) {
            // 系统栏以悬浮方式出现，拖动中放回状态栏时黑屏不会被 inset 挤动
            w.setDecorFitsSystemWindows(false);
        }

        screenH = getResources().getDisplayMetrics().heightPixels;
        blackRoot = new FrameLayout(this);
        blackRoot.setBackgroundColor(Color.BLACK);
        setContentView(blackRoot);
        listenSwipeUp();

        armedAt = SystemClock.elapsedRealtime() + 800;
        listenUnlock();
    }

    private boolean armed() {
        return SystemClock.elapsedRealtime() >= armedAt;
    }

    /**
     * 上滑解锁：黑屏跟着手指整体上移，越过后松手即完成退出。
     * 根视图移动会露出锁屏前的界面（窗口半透明），体感和系统锁屏一致。
     */
    private void listenSwipeUp() {
        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        final float threshold = screenH * 0.08f;
        final float minVelocity = 800f; // px/s
        blackRoot.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    touchDownY = ev.getRawY();
                    touchDownAt = ev.getEventTime();
                    swiping = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (!armed()) return true;
                    float dy = Math.min(0, ev.getRawY() - touchDownY);
                    if (dy < -slop) {
                        swiping = true;
                        if (!barsShown) {
                            // 确认是上滑就把系统栏放回来：通知栏和主体一起动，
                            // 不会出现主体上滑、栏过一会才补上
                            barsShown = true;
                            muteBarUntil = SystemClock.elapsedRealtime() + 400;
                            showBars();
                        }
                        blackRoot.setTranslationY(dy);
                        blackRoot.setAlpha(1f + dy / screenH);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    if (!armed() || unlocking) {
                        swiping = false;
                        return true;
                    }
                    float dy = ev.getRawY() - touchDownY;
                    float vy = dy / Math.max(1, ev.getEventTime() - touchDownAt) * 1000f;
                    // 滑得够远或够快都算解锁；轻点、下滑退回黑屏
                    if (swiping && (-dy >= threshold || vy <= -minVelocity)) unlock();
                    else springBack();
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    if (!unlocking) springBack();
                    return true;
            }
            return false;
        });
    }

    /** 手势不够解锁：黑屏滑回原位，系统栏重新收起 */
    private void springBack() {
        swiping = false;
        if (barsShown) {
            barsShown = false;
            muteBarUntil = SystemClock.elapsedRealtime() + 400;
            hideBars();
        }
        blackRoot.animate().translationY(0f).alpha(1f).setDuration(OUT_MS).start();
    }

    /**
     * 手势解锁信号源：系统栏从隐藏变可见的瞬间。全版本可用
     * （API 30+ 标记过时但仍工作），等价换 WindowInsets 回调要按版本写两套，不值。
     */
    private void listenUnlock() {
        // 只盯状态栏+导航栏这两个标记：全屏沉浸下二者都清零，滑出瞬时栏即触发；
        // 窗口自身的 inset 变化（刘海避让等）不动这两个标记，不会误触
        final int bars = View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION;
        getWindow().getDecorView().setOnSystemUiVisibilityChangeListener(visibility -> {
            // 自己上滑时主动放回系统栏也会走到这里，静默期内的变化不当解锁信号
            if (unlocking || SystemClock.elapsedRealtime() < muteBarUntil) return;
            if ((visibility & bars) != bars && armed()) unlock();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        ScreenKeeper.setBlackVisible(true);
        swiping = false;
        barsShown = false;
        muteBarUntil = 0;
        blackRoot.setTranslationY(0f);
        blackRoot.setAlpha(1f);
        hideBars();
    }

    /** 用 onStop 而不是 onPause：权限弹窗等瞬时界面盖上来时，黑屏还在，球不能又浮回去 */
    @Override
    protected void onStop() {
        super.onStop();
        ScreenKeeper.setBlackVisible(false);
    }

    /**
     * 通知栏拉满盖住窗口、底部上滑手势切走，都会走到这里——第二路解锁信号，
     * 与系统栏可见回调互为兜底（各家系统手势路径不一，双保险）。
     */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
        else if (armed()) unlock();
    }

    /** 屏蔽返回，防止绕过模拟锁屏 */
    @Override
    public void onBackPressed() {
    }

    /** 统一解锁出口：恢复系统栏，黑屏整体上滑淡出，状态栏与主体同步过渡 */
    private void unlock() {
        if (unlocking) return;
        unlocking = true;
        swiping = false;
        barsShown = true;
        muteBarUntil = SystemClock.elapsedRealtime() + 400;
        showBars();
        blackRoot.animate()
                .translationY(-screenH)
                .alpha(0f)
                .setDuration(OUT_MS)
                .withEndAction(() -> {
                    finish();
                    overridePendingTransition(0, 0);
                })
                .start();
    }

    /** 收起系统栏：黑屏必须连状态栏一起盖住，否则时钟电量还亮着 */
    private void hideBars() {
        View decor = getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController ic = decor.getWindowInsetsController();
            if (ic == null) return;
            ic.setSystemBarsBehavior(
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            ic.hide(WindowInsets.Type.systemBars());
        } else {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    /** 解锁时把系统栏放回来，让通知栏跟着主体一起过渡 */
    private void showBars() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        View decor = getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController ic = decor.getWindowInsetsController();
            if (ic != null) ic.show(WindowInsets.Type.systemBars());
        } else {
            // 只显示栏，不让 inset 挤压黑屏（与 30+ 的 decorFitsSystemWindows=false 对齐）
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }
}
