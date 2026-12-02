package io.github.wumisc.dozebeat;

import android.os.Bundle;
import android.util.Log;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;


import io.github.wumisc.dozebeat.xposed.AodProbeHook;
import io.github.wumisc.dozebeat.xposed.ProbeConfig;

/**
 * libxposed API 102 入口。
 *
 * 生命周期：
 *  - onModuleLoaded：每个作用域进程加载一份模块时触发（此时才允许做初始化）；
 *  - onPackageLoaded：目标包类加载器就绪，挂 AOD 探针 hook；
 *  - onHotReloading / onHotReloaded：模块热重载前后，用于保存配置并原子替换 hook。
 *
 * 注意：API102 起模块不再注入自身进程，所以"模块是否生效"不能靠静态标志自检，
 * 设置页改用 XposedService 查询框架 / 作用域 / 运行目标（见 ModuleServiceBridge）。
 */
public class DozeBeatModule extends XposedModule {

    private static final String TAG = "DozeBeat";

    /** 只对 AOD 宿主注入：SystemUI（doze/dream 基线）与万象息屏（HyperOS 独立宿主） */
    private static final java.util.Set<String> HOST_PACKAGES = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.android.systemui", "com.miui.aod"));

    private static final java.util.Set<String> HOST_PROCESSES = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.android.systemui", "com.miui.aod"));


    /** 当前进程的包名（onPackageLoaded 里记录，供热重载时复用） */
    private static String sPackageName = "";

    public DozeBeatModule() {
        super();
    }

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        try {
            log(Log.INFO, TAG, "module loaded in " + param.getProcessName()
                    + " api=" + getApiVersion()
                    + " framework=" + getFrameworkName() + " " + getFrameworkVersion());
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) {
        try {
            String pkg = param.getPackageName();
            String proc = processName();
            // API102 会对进程里每个已加载的包各回调一次（含 "android" 这种框架包），
            // 只认宿主进程/宿主包，避免把探针挂到无关包上、让注入回执变成 "android"。
            if (!HOST_PACKAGES.contains(pkg) && !HOST_PROCESSES.contains(proc)) {
                return;
            }
            sPackageName = HOST_PACKAGES.contains(pkg) ? pkg : proc;
            AodProbeHook.install(this, sPackageName, param.getDefaultClassLoader());
        } catch (Throwable t) {
            // 宿主是 SystemUI：入口异常绝不能冒泡，否则重启循环 → 框架安全模式
            try {
                log(Log.ERROR, TAG, "onPackageLoaded failed: " + t);
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * 热重载前：把新配置（颜色 / 开关）落到旧一代的静态配置里，
     * 让已经挂在窗口上的测试层立即变色，再交给框架替换代码。
     */
    @Override
    public boolean onHotReloading(XposedModuleInterface.HotReloadingParam param) {
        try {
            Bundle extras = param.getExtras();
            ProbeConfig.apply(extras);
            boolean burst = extras != null && extras.getBoolean(ProbeConfig.KEY_BURST, false);
            AodProbeHook.applyConfigToLayers(burst);
            log(Log.INFO, TAG, "hot reloading in " + sPackageName
                    + " color=#" + Integer.toHexString(ProbeConfig.color())
                    + " enabled=" + ProbeConfig.enabled());
            // 没有需要跨代保留的对象：不设 savedInstanceState，避免旧 classloader 被引用
            return true;
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "onHotReloading failed: " + t);
            return true; // 宁可继续重载，也不要卡死在旧代码上
        }
    }

    /**
     * 热重载后：新一代模块类加载器是目标 ClassLoader 的子级，
     * 直接用它重新挂 hook；同一 id 会被框架原子替换，不会叠加。
     */
    @Override
    public void onHotReloaded(XposedModuleInterface.HotReloadedParam param) {
        try {
            ProbeConfig.apply(param.getExtras());
            String proc = param.getProcessName();
            if (proc != null && !proc.isEmpty()) sPackageName = proc;
            if (sPackageName.isEmpty()) sPackageName = processName();
            AodProbeHook.applyConfigToLayers(false);
            log(Log.INFO, TAG, "hot reloaded in " + param.getProcessName()
                    + " extras=" + (param.getExtras() == null ? "null" : param.getExtras().keySet()));
            AodProbeHook.reinstall(this, sPackageName, getClass().getClassLoader());
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "onHotReloaded failed: " + t);
        }
    }

    /** 当前进程名；拿不到就回退到已记录包名，保证注入仍能继续 */
    private static String processName() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object cur = at.getMethod("currentProcessName").invoke(null);
            if (cur instanceof String) return (String) cur;
        } catch (Throwable ignored) {
        }
        return sPackageName;
    }

    /** 供 hook 侧写日志：统一走框架日志，不依赖 android.util.Log 的 tag 过滤 */
    void logInfo(String event, String detail) {
        try {
            log(Log.INFO, TAG, event + ": " + detail);
        } catch (Throwable ignored) {
        }
    }
}