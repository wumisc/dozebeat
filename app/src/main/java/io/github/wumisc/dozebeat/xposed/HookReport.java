package io.github.wumisc.dozebeat.xposed;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import io.github.libxposed.api.XposedInterface;

/**
 * hook 侧日志与证据回传（API102）。
 *
 * - 日志走框架：LSPosed 日志页可直接看到，不依赖 logcat tag；
 * - 证据走显式广播给模块 App（只带字符串），SystemUI 进程没有模块私有目录权限；
 * - 两者都吞异常：探针永远不能影响宿主。
 */
final class HookReport {

    private static final String SELF_PKG = "io.github.wumisc.dozebeat";
    private static final String ACTION = "io.github.wumisc.dozebeat.HOOK_EVENT";
    private static final String TAG = "DozeBeat";
    private static final int MAX_DETAIL = 2000;
    private static int sent = 0;

    private HookReport() { }

    static void log(XposedInterface api, String event, String detail) {
        try {
            api.log(Log.INFO, TAG, "[" + event + "] " + detail);
        } catch (Throwable ignored) {
        }
    }

    static void report(Context ctx, String process, String event, String detail) {
        // 不再限制总条数：旧实现 300 条后永久静默，导致后期日志全部显示"无事件"
        try {
            if (ctx == null) return;
            Intent i = new Intent(ACTION);
            i.setPackage(SELF_PKG);
            i.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            i.putExtra("process", process);
            i.putExtra("event", event);
            i.putExtra("detail", detail == null ? "" :
                    (detail.length() > MAX_DETAIL ? detail.substring(0, MAX_DETAIL) : detail));
            i.putExtra("ts", System.currentTimeMillis());
            ctx.sendBroadcast(i);
            if (sent < 10_000_000) sent++;
        } catch (Throwable ignored) {
            // 广播被拒：至少框架日志里有记录
        }
    }
}