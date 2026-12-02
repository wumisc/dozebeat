package io.github.wumisc.dozebeat;

import android.util.Log;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import io.github.wumisc.dozebeat.xposed.AodProbeHook;

/**
 * Xposed 入口（M0 探针）。
 *
 * 只做三件事：
 *  1. 模块自身进程：置激活标志，供设置页自检；
 *  2. AOD 宿主进程（SystemUI / 独立 AOD 应用）：安装探针 hook，
 *     向 AOD 窗口注入 1px 红色测试层并回传证据；
 *  3. 其他进程：一律不碰。
 *
 * 防崩原则与 RGBBeat 相同：入口兜住一切异常。宿主是 SystemUI 时，
 * 冒泡异常会造成重启循环 → LSPosed 安全模式 → 全部模块被禁用。
 */
public class XposedInit implements IXposedHookLoadPackage {

    private static final String TAG = "DozeBeatXposed";
    private static final String SELF_PKG = "io.github.wumisc.dozebeat";

    /** M0 作用域内的 AOD 宿主候选；与 xposed_scope 数组保持一致 */
    private static final Set<String> AOD_HOSTS = new HashSet<>(Arrays.asList(
            "com.android.systemui",
            "com.miui.aod",
            "com.oplus.aod",
            "com.hihonor.aod",
            "com.vivo.aod",
            "com.samsung.android.app.aodservice"
    ));

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            handleSafe(lpparam);
        } catch (Throwable t) {
            Log.w(TAG, "handleLoadPackage failed in "
                    + (lpparam == null ? "?" : lpparam.packageName) + ": " + t);
        }
    }

    private void handleSafe(XC_LoadPackage.LoadPackageParam lpparam) {
        String pkg = lpparam.packageName;
        if (pkg == null) return;

        if (SELF_PKG.equals(pkg)) {
            ModuleStatus.active = true;
            Log.i(TAG, "module active (self process)");
            return;
        }

        if (!AOD_HOSTS.contains(pkg)) return;

        // One UI 保护：Knox/DEFEX 下第三方注入可能触发完整性判定，
        // M0 首发 HyperOS，三星一律跳过（M4 再单独评估独立 AOD 进程方案）。
        String mf = android.os.Build.MANUFACTURER == null
                ? "" : android.os.Build.MANUFACTURER.toLowerCase();
        if (mf.contains("samsung")) {
            Log.i(TAG, "Samsung detected, skip injection (Knox-safe)");
            return;
        }

        AodProbeHook.install(lpparam);
    }
}