package io.github.wumisc.dozebeat.xposed;

import android.content.Context;
import android.content.Intent;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * hook 侧证据回传：XposedBridge.log（LSPosed 日志可查）+ 显式广播给模块 App
 * （App 侧 HookEventReceiver 落盘 hook_events.jsonl，最终并入 probe.json）。
 *
 * 宿主进程（SystemUI / AOD 应用）没有模块私有目录的写权限，
 * 因此不直接写文件；广播失败静默降级为仅 LSPosed 日志。
 */
final class HookReporter {

    private static final String SELF_PKG = "io.github.wumisc.dozebeat";
    private static final String ACTION = "io.github.wumisc.dozebeat.HOOK_EVENT";
    private static final int MAX_DETAIL = 2000;
    /** 每进程事件上限：SystemUI 窗口事件很多，探针绝不刷屏 */
    private static final int MAX_EVENTS = 300;

    private static Context appContext;
    private static int sent = 0;

    private HookReporter() { }

    static void report(String process, String event, String detail) {
        String d = detail == null ? "" :
                (detail.length() > MAX_DETAIL ? detail.substring(0, MAX_DETAIL) : detail);
        try {
            XposedBridge.log("[DozeBeat] " + process + " " + event + ": " + d);
        } catch (Throwable ignored) {
        }
        if (sent >= MAX_EVENTS) return;
        try {
            Context ctx = context();
            if (ctx == null) return;
            Intent i = new Intent(ACTION);
            i.setPackage(SELF_PKG);
            i.putExtra("process", process);
            i.putExtra("event", event);
            i.putExtra("detail", d);
            i.putExtra("ts", System.currentTimeMillis());
            ctx.sendBroadcast(i);
            sent++;
        } catch (Throwable ignored) {
            // 广播被拒/进程未就绪：只保留 LSPosed 日志
        }
    }

    private static Context context() {
        if (appContext != null) return appContext;
        try {
            Object app = XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("android.app.ActivityThread", null),
                    "currentApplication");
            if (app instanceof Context) {
                appContext = (Context) app;
            }
        } catch (Throwable ignored) {
        }
        return appContext;
    }
}