package com.tinyblock.app;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Build;
import android.view.accessibility.AccessibilityEvent;

/**
 * 息屏锁屏的载体：performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)（API 28+）
 * 是第三方应用唯一能「真息屏」的公开途径——等价按电源键，屏幕物理熄灭，
 * 任何悬浮窗/小窗/状态栏随屏幕一起消失，显示功耗归零。
 * 黑屏遮罩做不到这些：Activity 层级低于其他应用的悬浮窗，压不住。
 * 服务本身不处理任何事件，只借无障碍通道执行这一个动作；
 * 需用户在系统「无障碍」设置里手动启用，未启用时锁屏回退为标准黑屏。
 */
public class LockA11yService extends AccessibilityService {

    private static LockA11yService instance;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    /** 设置页判断能否引导/提示用：服务在跑且系统支持锁屏动作 */
    public static boolean ready() {
        return instance != null && Build.VERSION.SDK_INT >= 28;
    }

    /** 等价按电源键息屏；服务未启用或系统不支持时返回 false */
    public static boolean lockScreen() {
        LockA11yService s = instance;
        if (s == null || Build.VERSION.SDK_INT < 28) return false;
        return s.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }
}
