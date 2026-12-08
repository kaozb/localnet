package com.tinyblock.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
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
 * 解锁无屏幕内按钮，两种手势等价：
 * 下拉通知栏——沉浸模式下滑入的是透明瞬时栏，拉到顶会盖住本窗口并夺走窗口焦点；
 * 底部上滑手势——系统手势导航接管，切走后窗口同样失去焦点。
 * 两路在 onWindowFocusChanged(false) 汇合 finish()，轻微下拉的半透明遮罩
 * 不抢焦点、松手自动收回，不会误触。
 * <p>
 * 启动静默期：onCreate 到沉浸标记生效之间系统会回调一次「无栏可见」，
 * 窗口焦点在启动转场时也会 true→false 抖动——两路信号在头几百毫秒必然
 * 各误触发一次，黑屏刚点开就自己退出（暗一下又亮）。故启动后 800ms 内
 * 解锁信号一律忽略。
 * <p>
 * 两种锁屏方式（EXTRA_MODE，设置页选择）：
 * 标准＝只靠本 Activity，其他应用的悬浮窗（TYPE_APPLICATION_OVERLAY）层级高于
 * Activity，仍浮在黑屏上面；全覆盖＝在黑屏之上再挂一层自家全屏纯黑悬浮窗——
 * 同类型悬浮窗按添加先后排序，后加的压在最上层，把先挂的其他应用悬浮窗一起盖黑。
 * 两种都是纯黑背景 + 最低背光，省电程度一致。
 */
public class BlackActivity extends Activity {

    public static final String EXTRA_MODE = "lockMode";
    /** 全覆盖模式：黑屏 Activity 之上再压一层全屏黑悬浮窗 */
    private static final int MODE_COVER = 1;

    /** 解锁信号的生效时刻（onCreate 起算），之前的信号是启动过渡的抖动 */
    private long armedAt;
    /** 全覆盖模式的黑悬浮窗，标准模式为 null */
    private View cover;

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
        setContentView(new FrameLayout(this));
        armedAt = SystemClock.elapsedRealtime() + 800;
        listenUnlock();
        if (getIntent().getIntExtra(EXTRA_MODE, 0) == MODE_COVER) addCover();
    }

    /**
     * 全覆盖模式：挂一层全屏纯黑 TYPE_APPLICATION_OVERLAY。
     * 其他应用的悬浮窗与本窗口同类型，同类型按添加先后排序、后加的在上——
     * 锁屏时最后挂出，即可压住已在显示的小窗/悬浮窗。
     * 不抢焦点（NOT_FOCUSABLE），解锁仍走本 Activity 的焦点/系统栏信号。
     */
    private void addCover() {
        WindowManager ow = (WindowManager) getApplicationContext()
                .getSystemService(Context.WINDOW_SERVICE);
        if (ow == null) return;
        View v = new View(this);
        v.setBackgroundColor(Color.BLACK);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.OPAQUE);
        try {
            ow.addView(v, lp);
            cover = v;
        } catch (Exception ignored) {
            // 悬浮窗权限被撤等情况：退化为标准模式，不拦锁屏本身
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (cover != null) {
            WindowManager ow = (WindowManager) getApplicationContext()
                    .getSystemService(Context.WINDOW_SERVICE);
            try {
                if (ow != null) ow.removeView(cover);
            } catch (Exception ignored) {
            }
            cover = null;
        }
    }

    private boolean armed() {
        return SystemClock.elapsedRealtime() >= armedAt;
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
            if ((visibility & bars) != bars && armed()) finish();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        ScreenKeeper.setBlackVisible(true);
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
        else if (armed()) finish();
    }

    /** 屏蔽返回，防止绕过模拟锁屏 */
    @Override
    public void onBackPressed() {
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
}
