package io.github.wumisc.dozebeat.xposed;

import android.app.KeyguardManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.PowerManager;
import android.os.SystemClock;
import android.service.dreams.DreamService;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.wumisc.dozebeat.core.AodKeyCatalog;
import io.github.wumisc.dozebeat.core.CandidateClasses;
import io.github.wumisc.dozebeat.core.RomId;
import io.github.wumisc.dozebeat.effect.AodEffectView;
import io.github.wumisc.dozebeat.effect.EffectSettings;

/**
 * M0 探针 hook（libxposed API 102 版）。
 *
 * 三条注入策略与 M0 计划一致：
 *  S1 DreamService 生命周期（AOSP / 多数 ROM 的 doze 基线）；
 *  S2 WindowManagerGlobal.addView 捕获（独立 AOD 应用与关键词窗口）；
 *  S3 候选类扫描（只记证据，给 M1 固化适配器）。
 *
 * 热重载支持：
 *  - 所有 hook 使用固定 id（doze.dream.start / doze.wm.add …），重载时同 id 原子替换；
 *  - 配置（颜色 / 开关 / 线高）由 ProbeConfig 承载，onHotReloading 里更新，
 *    已挂载的测试层通过配置广播立即重绘，不需要系统重启。
 */
public final class AodProbeHook {

    private static final String SYSTEMUI = "com.android.systemui";
    private static final String CONFIG_ACTION = "io.github.wumisc.dozebeat.CONFIG";
    private static final String LYRIC_ACTION = "io.github.wumisc.dozebeat.LYRIC";
    private static final String PING_ACTION = "io.github.wumisc.dozebeat.PING";
    private static final String HELLO_ACTION = "io.github.wumisc.dozebeat.HELLO";
    private static final String HIDE_ACTION = "io.github.wumisc.dozebeat.HIDE";
    private static final String APP_PACKAGE = "io.github.wumisc.dozebeat";
    private static final int MAX_FAILURES = 8;

    private static final String[] BAD_WINDOWS = {
            "statusbar", "status_bar", "notification", "navbar", "navigationbar",
            "keyguard", "recents", "assist", "volume", "toast", "inputmethod",
            "splash", "starting", "launcher"};


    private static int failures = 0;
    private static volatile boolean fuseBlown = false;
    private static volatile boolean receiverRegistered = false;

    /**
     * 屏幕状态以广播为准，不用 isInteractive() 现查。
     *
     * HyperOS 收到通知时 AOD 会"亮一下"，isInteractive() 在 true/false 之间抖，
     * 按它算可见性会出现整屏闪一下。广播是离散事件，不会抖。
     */
    private static volatile int seenWindows = 0;

    private static volatile boolean sScreenOff = false;
    private static volatile boolean sScreenStateKnown = false;
    private static volatile long sScreenStateAt = 0L;

    /** 只有 AOD/doze 窗口里的层才允许 VISIBLE，普通窗口一律 GONE */
    private static final java.util.Map<View, Boolean> AOD_WINDOWS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final List<WeakReference<View>> LAYERS = new ArrayList<>();

    /** 官方「息屏与锁屏编辑」(com.miui.aod) 插件生命周期：只有它说进入 AOD 才允许显示 */
    private static volatile boolean sPluginHooked = false;
    private static volatile boolean sAodStarted = false;
    private static volatile String sDozeState = "";
    private static volatile WeakReference<ViewGroup> sOfficialContainer = null;
    private static volatile WeakReference<Context> sLastContext = null;
    private static volatile boolean sInstallingPluginHooks = false;
    private static final java.util.Set<String> HOOKED_PLUGIN_CLASSES =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    private static volatile XposedModule sModule;
    private static volatile String sPkg = "";

    private AodProbeHook() { }

    public static void install(XposedModule module, String pkg, ClassLoader cl) {
        if (pkg == null || pkg.isEmpty()) {
            HookReport.log(module, "install_skip", "empty pkg");
            return;
        }
        if (shouldSkipInstall()) {
            HookReport.log(module, "install_skip", "debounce 5s");
            return;
        }
        sModule = module;
        sPkg = pkg;
        installInternal(module, pkg, cl);
    }

    /**
     * 统一应用当前配置到已挂载的层（广播和框架热重载两条路都走这里）。
     * 这样即使广播被 ROM 拦掉，只要热重载能到，颜色/文字/高潮也能生效。
     */
    public static void applyConfigToLayers(boolean burst) {
        for (WeakReference<View> ref : new ArrayList<>(LAYERS)) {
            View v = ref.get();
            if (v == null) continue;
            try {
                if (!matchesMode(v, ProbeConfig.mode())) {
                    ViewGroup parent = (v.getParent() instanceof ViewGroup)
                            ? (ViewGroup) v.getParent() : null;
                    if (parent != null) {
                        parent.removeView(v);
                        LAYERS.remove(ref);
                        attach(parent, "config_retype");
                    }
                    continue;
                }
                if (v instanceof AodEffectView) {
                    AodEffectView fx = (AodEffectView) v;
                    fx.apply(ProbeConfig.toSettings());
                    if (burst) fx.burst();
                } else {
                    v.getLayoutParams().height = Math.max(1, ProbeConfig.thicknessDp());
                    v.requestLayout();
                }
                applyVisibility(v);
                v.invalidate();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 热重载后重新挂载：同一 id 会被框架原子替换，不会叠加 */
    private static volatile long sLastInstallAt = 0L;
    private static volatile long sLastCreateAt = 0L;
    private static volatile boolean sForceRebuild = false;

    /** onPackageLoaded 在 HyperOS 上会对同一宿主反复触发，5 秒内重复安装直接忽略 */
    private static boolean shouldSkipInstall() {
        long now = System.currentTimeMillis();
        if (now - sLastInstallAt < 5000L) return true;
        sLastInstallAt = now;
        return false;
    }

    public static void reinstall(XposedModule module, String pkg, ClassLoader cl) {
        sLastInstallAt = System.currentTimeMillis();
        sModule = module;
        sPkg = pkg;
        HookReport.log(module, "hot_reload_reinstall", "pkg=" + pkg + " cl=" + cl);
        installInternal(module, pkg, cl);
    }

    private static volatile String sInstalledPkg = "";
    private static volatile long sInstalledAt = 0L;

    private static void installInternal(XposedModule module, String pkg, ClassLoader cl) {
        if (fuseBlown) return;
        long now = System.currentTimeMillis();
        if (pkg.equals(sInstalledPkg) && now - sInstalledAt < 3000L) {
            HookReport.log(module, "install_skip", "duplicate within 3s: " + pkg);
            return;
        }
        sInstalledPkg = pkg;
        sInstalledAt = now;
        // 每代安装递增世代号：只让最新世代处理屏幕广播/扫描，老世代静默退出
        bumpGen();
        HookReport.log(module, "module_loaded", "pkg=" + pkg + " cl=" + cl);

        RomId rom = detectRom();
        HookReport.log(module, "rom_detected", rom.getId() + " / " + rom.getDisplayName());
        HookReport.report(appContext(cl), pkg, "rom_detected",
                rom.getId() + " / " + rom.getDisplayName());

        hello(module, cl, pkg);
        scanCandidateClasses(module, pkg, cl, rom);
        hookDreamLifecycle(module, pkg, cl);
        hookWindowManager(module, pkg, cl);
        hookAodPluginClasses(module, pkg, cl);
        // 回填上一代下发的配置（文字/颜色/开关），否则新世代会用默认值重建
        ProbeConfig.restore();
        restoreAodState();
    }

    /**
     * 注入成功回执：直接向模块 App 发一条 HELLO 广播。
     *
     * XposedService.runningTargets 有时是空的（框架尚未登记 / 进程刚起），
     * 这条回执来自宿主进程本身，能确定"代码真的进来了"，也能反证"没进来"。
     */
    private static void hello(XposedModule module, ClassLoader cl, String pkg) {
        try {
            Context ctx = appContext(cl);
            if (ctx == null) return;
            android.content.Intent i = new android.content.Intent(HELLO_ACTION)
                    .setPackage(APP_PACKAGE)
                    .addFlags(android.content.Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            i.putExtra("pkg", pkg);
            i.putExtra("pid", android.os.Process.myPid());
            i.putExtra("uid", android.os.Process.myUid());
            i.putExtra("api", 102);
            i.putExtra("at", System.currentTimeMillis());
            ctx.sendBroadcast(i);
        } catch (Throwable t) {
            HookReport.log(module, "hello_failed", String.valueOf(t));
        }
    }

    // ---------------- ROM 识别 ----------------

    private static RomId detectRom() {
        try {
            Map<String, String> props = new HashMap<>();
            Method get = Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class);
            for (String key : AodKeyCatalog.INSTANCE.getRomProps()) {
                Object v = get.invoke(null, key);
                if (v instanceof String && !((String) v).isEmpty()) {
                    props.put(key, (String) v);
                }
            }
            return RomId.Companion.detect(props,
                    safe(android.os.Build.MANUFACTURER), safe(android.os.Build.BRAND));
        } catch (Throwable t) {
            return RomId.AOSP;
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    // ---------------- S3 候选类扫描 ----------------

    private static void scanCandidateClasses(XposedModule module, String pkg, ClassLoader cl, RomId rom) {
        try {
            StringBuilder hit = new StringBuilder();
            StringBuilder miss = new StringBuilder();
            for (String name : CandidateClasses.INSTANCE.forRom(rom)) {
                boolean found;
                try {
                    Class.forName(name, false, cl);
                    found = true;
                } catch (Throwable t) {
                    found = false;
                }
                (found ? hit : miss).append(name).append(';');
            }
            HookReport.log(module, "class_scan", "hit=[" + hit + "] miss=[" + miss + "]");
            HookReport.report(appContext(cl), pkg, "class_scan", "hit=" + hit + " miss=" + miss);
        } catch (Throwable t) {
            HookReport.log(module, "class_scan_failed", String.valueOf(t));
        }
    }

    // ---------------- S1 DreamService ----------------

    private static void hookDreamLifecycle(XposedModule module, String pkg, ClassLoader cl) {
        try {
            Class<?> dream = Class.forName("android.service.dreams.DreamService", false, cl);
            Method start = dream.getDeclaredMethod("onDreamingStarted");
            Method stop = dream.getDeclaredMethod("onDreamingStopped");

            module.hook(start)
                    .setId("doze.dream.start")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object r;
                        try {
                            r = chain.proceed();
                        } catch (Throwable t) {
                            return null;
                        }
                        guard(() -> {
                            DreamService ds = (DreamService) chain.getThisObject();
                            if (ds.getWindow() == null) return;
                            attach(ds.getWindow().getDecorView(), "dream:" + ds.getClass().getName());
                        }, module);
                        return r;
                    });

            module.hook(stop)
                    .setId("doze.dream.stop")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object r;
                        try {
                            r = chain.proceed();
                        } catch (Throwable t) {
                            return null;
                        }
                        guard(() -> {
                            DreamService ds = (DreamService) chain.getThisObject();
                            if (ds.getWindow() == null) return;
                            detach(ds.getWindow().getDecorView(), "dream_stopped");
                        }, module);
                        return r;
                    });

            HookReport.log(module, "hook_installed", "DreamService lifecycle (api102)");
            HookReport.report(appContext(cl), pkg, "hook_installed", "DreamService lifecycle");
        } catch (Throwable t) {
            HookReport.log(module, "hook_skip", "DreamService: " + t);
            HookReport.report(appContext(cl), pkg, "hook_skip", "DreamService: " + t);
        }
    }

    // ---------------- 官方息屏插件（com.miui.aod 由 SystemUI 以插件类加载器加载） ----------------

    /**
     * 用户上传的「息屏与锁屏编辑」APK 就是官方 AOD 宿主：
     *  - com.miui.aod.doze.DozeServicePluginImpl 实现 SystemUI 的 DozeServicePlugin，
     *    由 SystemUI 在进程内用插件 ClassLoader 加载；
     *  - onDreamingStarted(ViewGroup) / onDreamingStopped() 是官方 AOD 生命周期的"开/关"；
     *  - 传入的 ViewGroup 是官方 AOD 容器（不是通知栏/状态栏），往这里挂特效就不会再动
     *    NotificationShadeWindowView 的子 View 顺序；
     *  - DozeMachine.transitionTo 带出官方状态：DOZE_AOD 才是真息屏显示，
     *    DOZE_PULSING（通知脉冲）/ DOZE_AOD_PAUSED / FINISH 一律不显示。
     *
     * 插件类不在 SystemUI 默认 ClassLoader 里，所以 hook 一次 ClassLoader.loadClass，
     * 等 com.miui.aod.doze.* 被加载出来时再给它挂生命周期 hook。
     */
    private static volatile boolean sClWatcherInstalled = false;

    private static void hookAodPluginClasses(XposedModule module, String pkg, ClassLoader cl) {
        if (!SYSTEMUI.equals(pkg) && !"com.miui.aod".equals(pkg)) return;
        // 如果 onPackageLoaded 直接给到了插件包 com.miui.aod 的 ClassLoader，直接挂生命周期
        try {
            Class<?> direct = Class.forName("com.miui.aod.doze.DozeServicePluginImpl", false, cl);
            if (direct != null) installPluginHooks(module, direct);
            Class<?> dm = Class.forName("com.miui.aod.doze.DozeMachine", false, cl);
            if (dm != null) installPluginHooks(module, dm);
        } catch (Throwable ignored) {
        }
        if (sClWatcherInstalled || sPluginHooked) return;
        try {
            Class<?> loaderCls = Class.forName("java.lang.ClassLoader", false, cl);
            sClWatcherInstalled = true;
            Method loadClass = loaderCls.getDeclaredMethod("loadClass", String.class, boolean.class);
            module.hook(loadClass)
                    .setId("doze.plugin.loadClass")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object r;
                        try {
                            r = chain.proceed();
                        } catch (Throwable t) {
                            sneakyThrow(t);
                            return null;
                        }
                        try {
                            if (r instanceof Class) {
                                List<?> args = chain.getArgs();
                                if (args.size() >= 1 && args.get(0) instanceof String) {
                                    String n = (String) args.get(0);
                                    if (n.startsWith("com.miui.aod.doze.")) {
                                        installPluginHooks(module, (Class<?>) r);
                                    }
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                        return r;
                    });
            HookReport.log(module, "hook_installed", "AOD plugin classloader watcher");
            // 如果插件类已经加载过（模块晚注入），从各线程上下文 ClassLoader 里找一遍
            scanLoadedAodClasses(module, cl);
        } catch (Throwable t) {
            HookReport.log(module, "hook_skip", "AOD plugin loadClass: " + t);
            HookReport.report(appContext(cl), pkg, "hook_skip", "AOD plugin loadClass: " + t);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneakyThrow(Throwable t) throws T {
        throw (T) t;
    }

    private static void scanLoadedAodClasses(XposedModule module, ClassLoader cl) {
        String[] names = {
                "com.miui.aod.doze.DozeServicePluginImpl",
                "com.miui.aod.doze.DozeService",
                "com.miui.aod.doze.DozeMachine"
        };
        java.util.Set<ClassLoader> loaders = new java.util.HashSet<>();
        if (cl != null) loaders.add(cl);
        try {
            ClassLoader sys = ClassLoader.getSystemClassLoader();
            if (sys != null) loaders.add(sys);
        } catch (Throwable ignored) {
        }
        try {
            for (Thread t : Thread.getAllStackTraces().keySet()) {
                ClassLoader l = t.getContextClassLoader();
                if (l != null) loaders.add(l);
            }
        } catch (Throwable ignored) {
        }
        // SystemUI 插件 ClassLoader 是 PathClassLoader，可能不是线程 context loader；
        // 从已加载类里反查父加载器再试一次。
        try {
            Class<?> sysui = Class.forName("com.android.systemui.SystemUIApplication", false, cl);
            ClassLoader l = sysui.getClassLoader();
            if (l != null) loaders.add(l);
        } catch (Throwable ignored) {
        }
        for (ClassLoader l : loaders) {
            for (String n : names) {
                try {
                    Class<?> c = Class.forName(n, false, l);
                    if (c != null) installPluginHooks(module, c);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static synchronized void installPluginHooks(XposedModule module, Class<?> c) {
        if (c == null || fuseBlown) return;
        String name = c.getName();
        if (!HOOKED_PLUGIN_CLASSES.add(name)) return;
        if (sInstallingPluginHooks) return;
        sInstallingPluginHooks = true;
        try {
            boolean hooked = false;
            if (name.endsWith(".DozeServicePluginImpl") || name.endsWith(".DozeService")) {
                String prefix = name.endsWith(".DozeServicePluginImpl") ? "doze.plugin" : "doze.service";
                try {
                    Method start = c.getDeclaredMethod("onDreamingStarted", ViewGroup.class);
                    module.hook(start)
                            .setId(prefix + ".start")
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                Object r;
                                try {
                                    r = chain.proceed();
                                } catch (Throwable t) {
                                    sneakyThrow(t);
                                    return null;
                                }
                                guard(() -> {
                                    List<?> args = chain.getArgs();
                                    ViewGroup container = (args.size() >= 1 && args.get(0) instanceof ViewGroup)
                                            ? (ViewGroup) args.get(0) : null;
                                    onOfficialAodStarted(container, prefix);
                                }, module);
                                return r;
                            });
                    hooked = true;
                } catch (Throwable t) {
                    HookReport.log(module, "hook_skip", name + ".onDreamingStarted: " + t);
                }
                try {
                    Method stop = c.getDeclaredMethod("onDreamingStopped");
                    module.hook(stop)
                            .setId(prefix + ".stop")
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                try {
                                    onOfficialAodStopped(prefix);
                                } catch (Throwable t) {
                                    HookReport.log(module, "aod_stop_failed", String.valueOf(t));
                                }
                                Object r;
                                try {
                                    r = chain.proceed();
                                } catch (Throwable t) {
                                    sneakyThrow(t);
                                    return null;
                                }
                                return r;
                            });
                    hooked = true;
                } catch (Throwable t) {
                    HookReport.log(module, "hook_skip", name + ".onDreamingStopped: " + t);
                }
            } else if (name.endsWith(".DozeMachine")) {
                try {
                    Method transition = null;
                    for (Method m : c.getDeclaredMethods()) {
                        if ("transitionTo".equals(m.getName()) && m.getParameterTypes().length == 2) {
                            transition = m;
                            break;
                        }
                    }
                    if (transition != null) {
                        final Method tm = transition;
                        module.hook(tm)
                                .setId("doze.machine.transition")
                                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                                .intercept(chain -> {
                                    Object r;
                                    try {
                                        r = chain.proceed();
                                    } catch (Throwable t) {
                                        sneakyThrow(t);
                                        return null;
                                    }
                                    guard(() -> {
                                        List<?> args = chain.getArgs();
                                        if (args.size() >= 1 && args.get(0) != null) {
                                            onDozeStateChanged(args.get(0).toString());
                                        }
                                    }, module);
                                    return r;
                                });
                        hooked = true;
                    }
                } catch (Throwable t) {
                    HookReport.log(module, "hook_skip", name + ".transitionTo: " + t);
                }
            }
            if (hooked) {
                sPluginHooked = true;
                try {
                    System.setProperty(pluginKey(), "1");
                } catch (Throwable ignored) {
                }
                HookReport.log(module, "plugin_hooked", name);
                HookReport.report(appContext(c.getClassLoader()), sPkg, "plugin_hooked", name);
            }
        } finally {
            sInstallingPluginHooks = false;
        }
    }

    private static String pluginKey() {
        return "dozebeat.plugin." + android.os.Process.myPid();
    }

    private static String aodKey() {
        return "dozebeat.aod." + android.os.Process.myPid();
    }

    private static String dozeStateKey() {
        return "dozebeat.doze." + android.os.Process.myPid();
    }

    private static boolean isPluginMode() {
        if (sPluginHooked) return true;
        try {
            return "1".equals(System.getProperty(pluginKey()));
        } catch (Throwable t) {
            return false;
        }
    }

    /** 官方 AOD 是否处于"息屏显示"激活状态（跨 classloader 世代从 System property 读取） */
    private static boolean isOfficialAodStarted() {
        try {
            if ("1".equals(System.getProperty(aodKey()))) return true;
            if ("0".equals(System.getProperty(aodKey()))) return false;
        } catch (Throwable ignored) {
        }
        return sAodStarted;
    }

    private static String currentDozeState() {
        try {
            String v = System.getProperty(dozeStateKey());
            if (v != null && !v.isEmpty()) return v;
        } catch (Throwable ignored) {
        }
        return sDozeState == null ? "" : sDozeState;
    }

    private static void restoreAodState() {
        try {
            String a = System.getProperty(aodKey());
            if ("1".equals(a)) sAodStarted = true;
            else if ("0".equals(a)) sAodStarted = false;
            String st = System.getProperty(dozeStateKey());
            if (st != null && !st.isEmpty()) sDozeState = st;
            String p = System.getProperty(pluginKey());
            if ("1".equals(p)) sPluginHooked = true;
        } catch (Throwable ignored) {
        }
    }

    private static void setAodStarted(boolean on) {
        sAodStarted = on;
        try {
            System.setProperty(aodKey(), on ? "1" : "0");
        } catch (Throwable ignored) {
        }
    }

    private static Context lastContext() {
        try {
            WeakReference<Context> ref = sLastContext;
            if (ref != null) {
                Context c = ref.get();
                if (c != null) return c;
            }
        } catch (Throwable ignored) {
        }
        try {
            return appContext(ClassLoader.getSystemClassLoader());
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 类似"息屏文件"的官方状态落盘：每次 AOD 开始/停止/状态变化写一份
     *  /data/user/0 或 /data/user_de/0 下 com.android.systemui/files/dozebeat_aod_state.txt，
     * 方便诊断与 App 侧通过 root 读取当前到底在 AOD 还是锁屏。
     */
    private static void writeAodStateFile(Context ctx, String reason) {
        if (ctx == null) ctx = lastContext();
        if (ctx == null) return;
        try {
            File dir = null;
            try {
                dir = ctx.getFilesDir();
            } catch (Throwable ignored) {
            }
            if (dir == null) {
                try {
                    dir = ctx.createDeviceProtectedStorageContext().getFilesDir();
                } catch (Throwable ignored) {
                }
            }
            if (dir == null) return;
            File f = new File(dir, "dozebeat_aod_state.txt");
            String body = "aod=" + (isOfficialAodStarted() ? "1" : "0")
                    + "\nstate=" + currentDozeState()
                    + "\ninteractive=" + (isScreenOn(ctx) ? "1" : "0")
                    + "\nkeyguard=" + (isKeyguardVisible(ctx) ? "1" : "0")
                    + "\nreason=" + reason
                    + "\nts=" + System.currentTimeMillis()
                    + "\npid=" + android.os.Process.myPid()
                    + "\n";
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(body.getBytes("UTF-8"));
            }
        } catch (Throwable ignored) {
        }
    }

    private static void onOfficialAodStarted(final ViewGroup container, String from) {
        Context ctx = container != null ? container.getContext() : lastContext();
        if (ctx != null) sLastContext = new WeakReference<>(ctx);
        setAodStarted(true);
        if (container != null) {
            sOfficialContainer = new WeakReference<>(container);
        }
        try {
            if (currentDozeState().isEmpty()) {
                System.setProperty(dozeStateKey(), "DOZE_AOD");
                sDozeState = "DOZE_AOD";
            }
        } catch (Throwable ignored) {
        }
        writeAodStateFile(ctx, "aod_started:" + from);
        HookReport.report(ctx, sPkg, "aod_official",
                "started from=" + from + " container="
                        + (container == null ? "null" : container.getClass().getName()
                        + " " + container.getWidth() + "x" + container.getHeight()));
        HookReport.log(sModule, "aod_official", "started from=" + from);
        final Context fctx = ctx;
        final Handler h = new Handler(Looper.getMainLooper());
        Runnable r = () -> {
            try {
                if (!isOfficialAodStarted()) return;
                if (isScreenOn(fctx) || isKeyguardVisible(fctx)) {
                    for (WeakReference<View> ref : new ArrayList<>(LAYERS)) applyVisibility(ref.get());
                    return;
                }
                ViewGroup target = container;
                if (target == null) {
                    WeakReference<ViewGroup> ref = sOfficialContainer;
                    if (ref != null) target = ref.get();
                }
                if (target != null) {
                    attach(target, "official_aod:" + from);
                } else {
                    sAllowLegacyScan = true;
                    lastRootScan = 0L;
                    try {
                        scanExistingRoots(fctx == null ? lastContext() : fctx);
                    } finally {
                        sAllowLegacyScan = false;
                    }
                }
            } catch (Throwable t) {
                HookReport.log(sModule, "aod_attach_failed", String.valueOf(t));
            }
        };
        h.post(r);
        h.postDelayed(r, 350L);
    }

    private static void onOfficialAodStopped(String from) {
        Context ctx = lastContext();
        setAodStarted(false);
        try {
            System.setProperty(dozeStateKey(), "FINISH");
            sDozeState = "FINISH";
        } catch (Throwable ignored) {
        }
        detachAllLayers("official_stop:" + from);
        writeAodStateFile(ctx, "aod_stopped:" + from);
        HookReport.report(ctx, sPkg, "aod_official", "stopped from=" + from);
        HookReport.log(sModule, "aod_official", "stopped from=" + from);
    }

    private static void onDozeStateChanged(String state) {
        if (state == null || state.isEmpty()) return;
        String prev = currentDozeState();
        if (state.equals(prev)) return;
        sDozeState = state;
        try {
            System.setProperty(dozeStateKey(), state);
        } catch (Throwable ignored) {
        }
        Context ctx = lastContext();
        HookReport.report(ctx, sPkg, "doze_state", prev + " -> " + state);
        writeAodStateFile(ctx, "doze_state:" + state);
        if ("FINISH".equals(state)) {
            // 官方状态机结束 doze：立刻摘掉特效层，锁屏/桌面绝不可能看到
            setAodStarted(false);
            detachAllLayers("doze_finish");
            return;
        }
        for (WeakReference<View> ref : new ArrayList<>(LAYERS)) applyVisibility(ref.get());
    }

    private static void detachAllLayers(String reason) {
        java.util.List<View> copy = new ArrayList<>();
        for (WeakReference<View> ref : new ArrayList<>(LAYERS)) {
            View v = ref.get();
            if (v != null) copy.add(v);
        }
        try {
            WeakReference<ViewGroup> ref = sOfficialContainer;
            ViewGroup c = ref == null ? null : ref.get();
            if (c != null) {
                View l = findLayer(c);
                if (l != null && !copy.contains(l)) copy.add(l);
            }
        } catch (Throwable ignored) {
        }
        for (View v : copy) {
            try {
                v.setVisibility(View.GONE);
                if (v.getParent() instanceof ViewGroup) {
                    ((ViewGroup) v.getParent()).removeView(v);
                }
            } catch (Throwable ignored) {
            }
        }
        LAYERS.clear();
        AOD_WINDOWS.clear();
        // 下次 AOD 重新建层，不能被 15 秒节流挡住
        sLastCreateAt = 0L;
        HookReport.log(sModule, "detach_all", reason + " removed=" + copy.size());
        HookReport.report(lastContext(), sPkg, "detach_all", reason + " removed=" + copy.size());
    }

    // ---------------- S2 WindowManagerGlobal ----------------

    private static void hookWindowManager(XposedModule module, String pkg, ClassLoader cl) {
        try {
            final Class<?> wmg = Class.forName("android.view.WindowManagerGlobal", false, cl);
            final boolean dedicatedAodHost = !SYSTEMUI.equals(pkg);
            int hooked = 0;

            // API102 的 hook id 是全局唯一的，一个方法一个 id：
            // addView 有多个重载，只挑参数最多的那个（最终都会走到它），避免同 id 冲突。
            Method addView = null;
            Method removeView = null;
            for (Method m : wmg.getDeclaredMethods()) {
                if ("addView".equals(m.getName())
                        && m.getParameterTypes().length >= 2
                        && View.class.isAssignableFrom(m.getParameterTypes()[0])) {
                    if (addView == null || m.getParameterTypes().length > addView.getParameterTypes().length) {
                        addView = m;
                    }
                } else if ("removeView".equals(m.getName())
                        && m.getParameterTypes().length == 1
                        && View.class.isAssignableFrom(m.getParameterTypes()[0])) {
                    removeView = m;
                }
            }

            if (addView != null) {
                {
                    hooked++;
                    module.hook(addView)
                            .setId("doze.wm.add")
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                Object r;
                                try {
                                    r = chain.proceed();
                                } catch (Throwable t) {
                                    return null;
                                }
                                guard(() -> {
                                    List<?> args = chain.getArgs();
                                    if (args.size() < 2 || !(args.get(0) instanceof View)) return;
                                    View root = (View) args.get(0);
                                    if (!(root instanceof ViewGroup)) return;
                                    String title = "";
                                    int type = -1;
                                    if (args.get(1) instanceof WindowManager.LayoutParams) {
                                        WindowManager.LayoutParams lp =
                                                (WindowManager.LayoutParams) args.get(1);
                                        title = String.valueOf(lp.getTitle());
                                        type = lp.type;
                                    }
                                    String desc = (title + " " + root.getClass().getName()).toLowerCase();
                                    if (seenWindows < 40) {
                                        seenWindows++;
                                        HookReport.report(root.getContext(), pkg, "window_seen",
                                                "type=" + type + " title=" + title
                                                        + " root=" + root.getClass().getName());
                                        if (desc.contains("gxzw_touch")) {
                                            captureFod(root);
                                        }
                                    }
                                    // 硬黑名单：状态栏 / 通知栏 / 导航栏 / 锁屏 / 最近任务
                                    // 这些窗口一旦被挂上全屏层，就是"半屏红条"这种事故。
                                    for (String bad : BAD_WINDOWS) {
                                        if (desc.contains(bad)) {
                                            HookReport.log(module, "attach_skip", "bad_window=" + desc);
                                            return;
                                        }
                                    }
                                    boolean keyword = false;
                                    for (String k : CandidateClasses.INSTANCE.getWindowKeywords()) {
                                        if (desc.contains(k)) { keyword = true; break; }
                                    }
                                    if (!keyword) return;
                                    HookReport.log(module, "window_added",
                                            "type=" + type + " title=" + title
                                                    + " root=" + root.getClass().getName());
                                    HookReport.report(root.getContext(), pkg, "window_added",
                                            "type=" + type + " title=" + title
                                                    + " root=" + root.getClass().getName());
                                    if (desc.contains("gxzw_touch")) {
                                        captureFod(root);
                                    }
                                    attach(root, "wm_addView");
                                }, module);
                                return r;
                            });
                }
            }
            if (removeView != null) {
                {
                    hooked++;
                    module.hook(removeView)
                            .setId("doze.wm.remove")
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                try {
                                    List<?> args = chain.getArgs();
                                    if (args.size() >= 1 && args.get(0) instanceof View) {
                                        View root = (View) args.get(0);
                                        if (root.findViewWithTag(TestLayerView.TAG_MARK) != null) {
                                            detach(root, "wm_removeView");
                                        }
                                    }
                                } catch (Throwable ignored) {
                                }
                                try {
                                    return chain.proceed();
                                } catch (Throwable t) {
                                    return null;
                                }
                            });
                }
            }
            HookReport.log(module, "hook_installed",
                    "WindowManagerGlobal add/remove methods=" + hooked + " (api102)");
            HookReport.report(appContext(cl), pkg, "hook_installed",
                    "WindowManagerGlobal methods=" + hooked);
            startRootHeartbeat(appContext(cl));
        } catch (Throwable t) {
            HookReport.log(module, "hook_skip", "WindowManagerGlobal: " + t);
            HookReport.report(appContext(cl), pkg, "hook_skip", "WindowManagerGlobal: " + t);
        }
    }

    // ---------------- 测试层挂载 ----------------

    private static boolean matchesMode(View v, String mode) {
        if (EffectSettings.MODE_LINE.equals(mode)) return v instanceof TestLayerView;
        return v instanceof AodEffectView;
    }

    /** 屏下指纹图标窗口实测坐标 → 归一化后交给粒子层，环才不会偏 */
    private static void captureFod(final View v) {
        try {
            v.postDelayed(() -> {
                try {
                    if (v.getWidth() <= 0 || v.getHeight() <= 0) return;
                    int[] loc = new int[2];
                    v.getLocationOnScreen(loc);
                    android.util.DisplayMetrics dm = v.getResources().getDisplayMetrics();
                    float nx = (loc[0] + v.getWidth() / 2f) / dm.widthPixels;
                    float ny = (loc[1] + v.getHeight() / 2f) / dm.heightPixels;
                    AodEffectView.setFingerprintCenter(nx, ny);
                    HookReport.report(v.getContext(), sPkg, "fod_measure",
                            "x=" + nx + " y=" + ny + " screen=" + dm.widthPixels + "x" + dm.heightPixels
                                    + " loc=" + loc[0] + "," + loc[1]);
                } catch (Throwable ignored) {
                }
            }, 300L);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 跨 classloader 查找特效层。
     * findViewWithTag 用对象相等比较，"dozebeat_layer" 这个 String 常量在不同 classloader
     * 里是两个不同实例，新世代永远找不到旧层，于是每装一次就多叠一层。
     */
    private static View findLayer(ViewGroup vg) {
        String want = TestLayerView.TAG_MARK;
        for (int i = 0; i < vg.getChildCount(); i++) {
            View c = vg.getChildAt(i);
            if (c == null) continue;
            Object tag = c.getTag();
            if (tag != null && want.equals(tag.toString())) return c;
        }
        return null;
    }

    private static Context ctxOf(View v) {
        return v.getContext();
    }

    /**
     * 层级：
     *  - 官方 AodView 容器：它自己的内容/背景子 View 是不透明的，垫在下面（负 Z）会被整个盖住
     *    （0.0.33 日志里层 vis=V 1280x2772 shown=true 但肉眼什么都看不到就是这个原因）。
     *    官方容器只承载 AOD，直接把特效置顶（translationZ=1 + bringToFront），透明区域仍能看到系统内容。
     *  - 旧的 NotificationShadeWindowView 兜底路径继续用负 Z，避免改变子 View 索引影响状态栏/通知。
     */
    private static void configureZOrder(View layer, ViewGroup root, String source) {
        try {
            if (source != null && source.startsWith("official_aod")) {
                layer.setTranslationZ(1f);
                try {
                    layer.bringToFront();
                } catch (Throwable ignored) {
                }
            } else {
                layer.setTranslationZ(-1f);
            }
        } catch (Throwable ignored) {
        }
    }

    private static synchronized void attach(View rootView, String source) {
        if (fuseBlown || !ProbeConfig.enabled() || !(rootView instanceof ViewGroup)) return;
        // 官方 AOD 插件已接管时，只允许挂到它给的官方 AOD 容器/兜底根，
        // 不再碰 NotificationShadeWindowView，避免影响通知、状态栏子 View 结构
        if (isPluginMode() && !source.startsWith("official_aod") && !"aod_fallback".equals(source)) {
            return;
        }
        ViewGroup root = (ViewGroup) rootView;
        String mode = ProbeConfig.mode();
        View existing = findLayer(root);
        if (sForceRebuild) {
            sForceRebuild = false;
            if (existing != null) {
                root.removeView(existing);
                final View stale = existing;
                LAYERS.removeIf(ref -> ref.get() == stale);
                existing = null;
                HookReport.report(ctxOf(root), sPkg, "layer_force_rebuild", "ok");
            }
        }
        // 历史版本可能在同一 root 上挂过多个层：全部清掉，只保留一个
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            java.util.List<View> dup = new java.util.ArrayList<>();
            for (int i = 0; i < vg.getChildCount(); i++) {
                View c = vg.getChildAt(i);
                if (c != null && c.getTag() != null
                        && TestLayerView.TAG_MARK.equals(c.getTag().toString())) dup.add(c);
            }
            if (dup.size() > 1) {
                for (int i = dup.size() - 1; i >= 0; i--) {
                    vg.removeView(dup.get(i));
                }
                existing = null;
                HookReport.report(ctxOf(root), sPkg, "layer_dup_clean", "removed=" + dup.size());
            }
        }

        // 模式切换必须换 View：线上留一个"线层"或文字模式留一个"粒子层"，
        // 就是"切到文字却还是两条红杠/切回线却不出线"的根因。
        // 另一个更隐蔽的情况：升级 APK 后 SystemUI 里挂着的还是上一版加载的旧 Class 实例，
        // 渲染代码永远停在旧版（"加了时钟却看不到"就是这个）。类对象不一致就必须换掉。
        // 版本号存在 contentDescription 里：旧实例（哪怕 Class 对象已换）也能可靠比对，
        // 且不会因为 hot reload 重新加载类而误判，避免每秒重建一次视图
        boolean staleClass = false;
        if (staleClass) {
            root.removeView(existing);
            final View stale = existing;
            LAYERS.removeIf(ref -> ref.get() == stale);
            existing = null;
            HookReport.report(ctxOf(root), sPkg, "layer_stale", "old=" + stale.getClass().getName());
        }
        if (existing != null && !matchesMode(existing, mode)) {
            root.removeView(existing);
            final View stale = existing;
            LAYERS.removeIf(ref -> ref.get() == stale);
            existing = null;
            HookReport.log(sModule, "layer_retype", "old -> " + mode);
        }

        if (existing != null) {
            if (existing instanceof AodEffectView) {
                ((AodEffectView) existing).apply(ProbeConfig.toSettings());
                existing.getLayoutParams().height = ViewGroup.LayoutParams.MATCH_PARENT;
            } else {
                existing.getLayoutParams().height = Math.max(1, ProbeConfig.thicknessDp());
            }
            AOD_WINDOWS.put(existing, Boolean.TRUE);
            configureZOrder(existing, root, source);
            applyVisibility(existing);
            existing.requestLayout();
            existing.invalidate();
            HookReport.log(sModule, "attach_reuse", "mode=" + mode + " root=" + root.getClass().getName());
            return;
        }

        // 建层频率闸：15 秒内同一进程只允许新建一次特效层。
        // HyperOS 上 onPackageLoaded 会连续触发，若无限制就会每秒重建，
        // 动画反复回到第一帧（看起来就是卡住、文字消失）。
        long nowMs = System.currentTimeMillis();
        if (nowMs - sLastCreateAt < 15_000L) {
            HookReport.log(sModule, "attach_throttle", "skip create in 15s");
            if (existing != null) {
                applyVisibility(existing);
            }
            return;
        }
        sLastCreateAt = nowMs;

        Context ctx = root.getContext();
        final Context traceCtx = ctx;
        View layer;
        ViewGroup.LayoutParams lp;
        if (EffectSettings.MODE_LINE.equals(mode)) {
            layer = new TestLayerView(ctx);
            int height = Math.max(1, ProbeConfig.thicknessDp());
            lp = (root instanceof FrameLayout)
                    ? new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height, Gravity.TOP)
                    : new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height);
        } else {
            AodEffectView fx = new AodEffectView(ctx);
            fx.setContentDescription("v" + AodEffectView.BUILD_TAG);
            AodEffectView.setTrace(msg -> HookReport.report(traceCtx, sPkg, "burst_trace", msg));
            fx.apply(ProbeConfig.toSettings());
            layer = fx;
            lp = (root instanceof FrameLayout)
                    ? new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP)
                    : new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT);
        }
        AOD_WINDOWS.put(layer, Boolean.TRUE);
        layer.setVisibility(View.GONE);
        root.addView(layer, lp);
        configureZOrder(layer, root, source);
        applyVisibility(layer);
        LAYERS.add(new WeakReference<>(layer));
        startVisibilityWatch();
        registerConfigReceiver(ctx);
        HookReport.log(sModule, "attach", "source=" + source + " mode=" + mode
                + " root=" + root.getClass().getName() + " children=" + root.getChildCount());
        HookReport.report(ctx, sPkg, "attach", "source=" + source + " mode=" + mode
                + " root=" + root.getClass().getName() + " children=" + root.getChildCount());
        final View probe = layer;
        final ViewGroup probeRoot = root;
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                HookReport.report(traceCtx, sPkg, "layer_state",
                        "vis=" + (probe.getVisibility() == View.VISIBLE ? "V" : "G")
                                + " " + probe.getWidth() + "x" + probe.getHeight()
                                + " shown=" + probe.isShown()
                                + " rootShown=" + probeRoot.isShown()
                                + " rootSize=" + probeRoot.getWidth() + "x" + probeRoot.getHeight()
                                + " off=" + !isScreenOn(traceCtx));
            } catch (Throwable t) {
                HookReport.report(traceCtx, sPkg, "layer_state", "err=" + t);
            }
        }, 1500L);
    }

    private static void detach(View rootView, String reason) {
        if (!(rootView instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) rootView;
        View layer = findLayer(root);
        if (layer == null) return;
        root.removeView(layer);
        LAYERS.removeIf(ref -> ref.get() == layer);
        AOD_WINDOWS.remove(layer);
        sLastCreateAt = 0L;
        HookReport.log(sModule, "detach", "reason=" + reason + " root=" + root.getClass().getName());
        HookReport.report(root.getContext(), sPkg, "detach",
                "reason=" + reason + " root=" + root.getClass().getName());
    }

    /**
     * 息屏后扫描 WindowManagerGlobal 里已经在的窗口根视图。
     *
     * HyperOS 4 的 AOD 不是新 addView 出来的（日志里只有 gxzw 指纹层），
     * 绝大多数情况下它复用了启动时就创建好的全屏容器（NotificationShade / Keyguard 容器）。
     * 这里把候选根视图的类名、尺寸全部回报，能挂就挂，挂不上也能从日志看出该挂哪个。
     */
    private static volatile String sLastScanSig = "";

    /** 心跳扫描：不依赖广播，保证一定拿到根视图列表（广播在部分 HyperOS 上收不到） */
    private static void startRootHeartbeat(final Context ctx) {
        final Handler h = new Handler(Looper.getMainLooper());
        h.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    scanExistingRootsQuiet(ctx);
                } catch (Throwable ignored) {
                }
                h.postDelayed(this, 10000L);
            }
        }, 1500L);
    }

    /** 扫描但不重复上报：根视图集合没变化就不写事件，避免刷爆日志 */
    private static long sLastQuietScan = 0L;

    private static void scanExistingRootsQuiet(Context ctx) {
        try {
            long now = System.currentTimeMillis();
            if (now - sLastQuietScan < 15000L) return;
            String sig = rootSignature();
            if (sig.equals(sLastScanSig)) return;
            sLastQuietScan = now;
            sLastScanSig = sig;
            scanExistingRoots(ctx);
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private static List<View> currentRoots() throws Throwable {
        Class<?> wmgClass = Class.forName("android.view.WindowManagerGlobal");
        Object wmg = wmgClass.getMethod("getInstance").invoke(null);
        Field viewsField = wmgClass.getDeclaredField("mViews");
        viewsField.setAccessible(true);
        return new ArrayList<>((List<View>) viewsField.get(wmg));
    }

    private static String rootSignature() throws Throwable {
        // 只看"全屏候选"的类名集合：尺寸抖动、子视图增删不再触发上报，避免日志被刷爆
        StringBuilder sb = new StringBuilder();
        int sw = 0, sh = 0;
        for (View v : currentRoots()) {
            if (sw == 0) {
                sw = v.getResources().getDisplayMetrics().widthPixels;
                sh = v.getResources().getDisplayMetrics().heightPixels;
            }
            if (v.getWidth() < sw * 0.8f || v.getHeight() < sh * 0.8f) continue;
            sb.append(v.getClass().getName()).append(';');
        }
        return sb.toString();
    }

    private static volatile boolean sAllowLegacyScan = false;

    private static void scanExistingRoots(Context ctx) {
        try {
            if (isPluginMode() && !sAllowLegacyScan) return;
            long now = System.currentTimeMillis();
            if (now - lastRootScan < 3000L) return;
            lastRootScan = now;

            Class<?> wmgClass = Class.forName("android.view.WindowManagerGlobal");
            Object wmg = wmgClass.getMethod("getInstance").invoke(null);
            Field viewsField = wmgClass.getDeclaredField("mViews");
            viewsField.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<View> roots = (List<View>) viewsField.get(wmg);

            int sw = ctx.getResources().getDisplayMetrics().widthPixels;
            int sh = ctx.getResources().getDisplayMetrics().heightPixels;
            StringBuilder seen = new StringBuilder();

            for (View v : new ArrayList<>(roots)) {
                if (!(v instanceof ViewGroup)) continue;
                // 有些系统窗口（如 wmshell.splashscreen）的 View 树创建在别的线程，
                // 从主线程读尺寸/可见性会抛 CalledFromWrongThreadException。
                // 只处理属于主线程 ViewRootImpl 的根视图。
                try {
                    Handler h = v.getHandler();
                    if (h == null || h.getLooper().getThread() != Looper.getMainLooper().getThread()) {
                        continue;
                    }
                } catch (Throwable ignored) {
                    continue;
                }
                ViewGroup root = (ViewGroup) v;
                int w = root.getWidth();
                int h = root.getHeight();
                String cls = root.getClass().getName();
                seen.append(cls).append('(').append(w).append('x').append(h).append("); ");
                if (w < sw * 0.8f || h < sh * 0.8f) continue;
                // 息屏时通知栏容器 onShown=false（窗口不可见但仍在 View 树里），
                // 这里不能再用 isShown 过滤，否则 AOD 期间永远挂不上层
                String lowCls = root.getClass().getName().toLowerCase();
                boolean isShade = lowCls.contains("notificationshade");
                if (!isShade && !root.isShown()) continue;
                View exist = findLayer(root);
                if (exist != null && exist.getClass() == (EffectSettings.MODE_LINE.equals(ProbeConfig.mode())
                        ? TestLayerView.class : AodEffectView.class)) continue;
                String low = cls.toLowerCase();
                if (low.contains("statusbar") || low.contains("navbar")
                        || low.contains("navigationbar")
                        || low.contains("gxzw") || low.contains("biometrics")
                        || low.contains("quick_open")) continue;
                if (!low.contains("notificationshade") && !low.contains("shade")) continue;

                HookReport.report(ctx, sPkg, "root_scan_hit", cls + " " + w + "x" + h);
                attach(root, isPluginMode() ? "aod_fallback" : "existing_root");
            }
            HookReport.report(ctx, sPkg, "root_scan", seen.toString());
            lastRootScan = System.currentTimeMillis();
        } catch (Throwable t) {
            HookReport.report(ctx, sPkg, "root_scan_failed", String.valueOf(t));
        }
    }

    private static volatile long lastRootScan = 0L;

    /** 屏幕状态跨 classloader 世代共享：新世代不会因为静态字段归零就"以为亮屏" */
    private static String screenKey() {
        return "dozebeat.off." + android.os.Process.myPid();
    }

    private static void restoreScreenState() {
        if (sScreenStateKnown) return;
        String v = System.getProperty(screenKey());
        if ("1".equals(v) || "0".equals(v)) {
            sScreenOff = "1".equals(v);
            sScreenStateKnown = true;
        }
    }

    private static boolean isScreenOn(Context ctx) {
        // 不信任可能过期的缓存：亮屏/锁屏必须立即隐藏特效，以 PowerManager 实测为准
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Service.POWER_SERVICE);
            if (pm != null) return pm.isInteractive();
        } catch (Throwable ignored) {
        }
        restoreScreenState();
        if (sScreenStateKnown) return !sScreenOff;
        return true;
    }

    /** 当前是否为锁屏亮屏态（屏幕亮着 + Keyguard 锁着）：此状态严禁显示特效 */
    private static boolean isKeyguardVisible(Context ctx) {
        try {
            KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
            return km != null && km.isKeyguardLocked() && isScreenOn(ctx);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 唯一可见性入口：启用 + 息屏 + 层在 AOD 窗口里，三者同时满足才可见 */
    private static volatile boolean sWatchStarted = false;

    private static String genKey() {
        return "dozebeat.gen." + android.os.Process.myPid();
    }

    private static int myGen() {
        try {
            String v = System.getProperty(genKey());
            return v == null ? 1 : Integer.parseInt(v);
        } catch (Throwable t) {
            return 1;
        }
    }

    private static int bumpGen() {
        int g = myGen() + 1;
        try {
            System.setProperty(genKey(), String.valueOf(g));
        } catch (Throwable ignored) {
        }
        return g;
    }

    /** 2 秒一次自校正：任何一次广播漏收、世代切换，都能在 2 秒内恢复正确显隐 */
    private static void startVisibilityWatch() {
        if (sWatchStarted) return;
        sWatchStarted = true;
        final Handler h = new Handler(Looper.getMainLooper());
        h.postDelayed(new Runnable() {
            @Override
            public void run() {
                for (WeakReference<View> ref : LAYERS) applyVisibility(ref.get());
                h.postDelayed(this, 1000L);
            }
        }, 1000L);
    }

    private static void applyVisibility(View v) {
        if (v == null) return;
        boolean aod = Boolean.TRUE.equals(AOD_WINDOWS.get(v));
        Context ctx = v.getContext();
        boolean screenOn = isScreenOn(ctx);
        boolean keyguard = isKeyguardVisible(ctx);
        boolean plugin = isPluginMode();
        boolean started = isOfficialAodStarted();
        String state = currentDozeState();
        // 官方状态机：只有 DOZE_AOD 是真息屏显示；DOZE_PULSING（通知脉冲）/
        // DOZE_AOD_PAUSED / DOZE_AOD_PAUSING / FINISH 全部隐藏。
        // 若状态机 hook 未命中（state 为空），退回只依赖 onDreamingStarted/Stopped。
        // 实测 HyperOS 4：DozeMachine 重建后会立刻把状态置为 INITIALIZED 并保持到 AOD 结束，
        // 同样属于官方 AOD 激活期，不能只认 DOZE_AOD，否则层永远是 GONE（0x0 不布局）。
        // 仅通知脉冲/暂停/结束状态隐藏。
        boolean stateOk = !plugin || state.isEmpty()
                || "DOZE_AOD".equals(state) || "INITIALIZED".equals(state);
        // 1 是 1、2 是 2：必须同时满足官方 AOD 已开始 + 屏幕熄灭 + 非锁屏亮屏态
        boolean visible = ProbeConfig.enabled() && aod && !screenOn && !keyguard
                && (!plugin || (started && stateOk));
        int want = visible ? View.VISIBLE : View.GONE;
        if (v.getVisibility() == want) return;
        v.setVisibility(want);
        try {
            HookReport.report(ctx, sPkg, "vis_state",
                    (visible ? "V" : "G") + " interactive=" + screenOn
                            + " keyguard=" + keyguard
                            + " off=" + !screenOn
                            + " plugin=" + plugin + " aodStarted=" + started
                            + " doze=" + state);
        } catch (Throwable ignored) {
        }
        writeAodStateFile(ctx, "vis_state:" + (visible ? "V" : "G"));
    }

    /**
     * 配置广播：模块 App 改了颜色/开关后即时重绘，不需要热重载、更不需要重启 SystemUI。
     * 动态注册，只在本进程存活期间有效。
     */
    private static synchronized void registerConfigReceiver(Context ctx) {
        // 跨 classloader 世代去重：静态字段每个世代各一份，用 System properties 做进程级标记，
        // 否则每代都注册一次广播接收器，一次息屏能触发十几轮扫描+挂载（rebuild 风暴）
        restoreScreenState();
        // 每个 classloader 世代各注册一次：旧世代只用 System property 去重会挡住新世代，
        // 新世代没有接收器就永远收不到息屏事件（层 GONE，日志里 attach 有、first_frame 没有）
        if (receiverRegistered) return;
        receiverRegistered = true;
        try {
            IntentFilter screenFilter = new IntentFilter();
            screenFilter.addAction(Intent.ACTION_SCREEN_ON);
            screenFilter.addAction(Intent.ACTION_SCREEN_OFF);
            screenFilter.addAction(Intent.ACTION_USER_PRESENT);
            final int gen = myGen();
            ctx.getApplicationContext().registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    if (gen != myGen()) return;
                    String action = intent.getAction();
                    boolean off = Intent.ACTION_SCREEN_OFF.equals(action);
                    boolean changed = !sScreenStateKnown || off != sScreenOff;
                    sScreenOff = off;
                    sScreenStateKnown = true;
                    sScreenStateAt = SystemClock.elapsedRealtime();
                    try {
                        System.setProperty(screenKey(), off ? "1" : "0");
                    } catch (Throwable ignored) {
                    }
                    if (changed) {
                        HookReport.report(c, sPkg, "screen_state",
                                action + " screenOff=" + sScreenOff);
                    }
                    for (WeakReference<View> ref : LAYERS) {
                        applyVisibility(ref.get());
                    }
                    writeAodStateFile(c, "screen:" + action + " off=" + sScreenOff);
                    if (sScreenOff && !isPluginMode()) {
                        new Handler(Looper.getMainLooper()).postDelayed(
                                () -> scanExistingRootsQuiet(c), 900L);
                    }
                }
            }, screenFilter);
            HookReport.report(ctx, sPkg, "screen_receiver", "registered");
            IntentFilter filter = new IntentFilter(CONFIG_ACTION);
            filter.addAction(HIDE_ACTION);
            filter.addAction(LYRIC_ACTION);
            filter.addAction(PING_ACTION);
            final int gen2 = myGen();
            ctx.getApplicationContext().registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    if (gen2 != myGen()) return;
                    if (PING_ACTION.equals(intent.getAction())) {
                        String info = "tag=" + AodEffectView.BUILD_TAG
                                + " pid=" + android.os.Process.myPid()
                                + " uid=" + android.os.Process.myUid();
                        HookReport.log(sModule, "pong", info);
                        HookReport.report(c.getApplicationContext(), sPkg, "pong", info);
                        return;
                    }
                    if (LYRIC_ACTION.equals(intent.getAction())) {
                        String lc = intent.getStringExtra("cur");
                        String ln = intent.getStringExtra("next");
                        String lt = intent.getStringExtra("title");
                        String raw = intent.getStringExtra("raw");
                        long posMs = intent.getLongExtra("posMs", -1L);
                        if (raw != null && !raw.isEmpty() && posMs >= 0L) {
                            ProbeConfig.setPushedLyric(lc, ln, lt, raw, posMs);
                        } else {
                            ProbeConfig.setPushedLyric(lc, ln, lt);
                        }
                        return;
                    }
                    if (intent.getBooleanExtra("resetIntro", false)) {
                        AodEffectView.resetIntroMemory();
                        return;
                    }
                    if (HIDE_ACTION.equals(intent.getAction())) {
                        // 急停：把已经挂上的层从窗口里摘掉，不依赖宿主重启
                        for (WeakReference<View> ref : new ArrayList<>(LAYERS)) {
                            View v = ref.get();
                            if (v == null) continue;
                            try {
                                if (v.getParent() instanceof ViewGroup) {
                                    ((ViewGroup) v.getParent()).removeView(v);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                        LAYERS.clear();
                        AOD_WINDOWS.clear();
                        sLastCreateAt = 0L;
                        HookReport.log(sModule, "hide_all", "layers cleared");
                        HookReport.report(c.getApplicationContext(), sPkg, "hide_all", "layers cleared");
                        return;
                    }
                    ProbeConfig.apply(intent.getExtras());
                    // App 主动下发配置时允许重建一次层，保证新代码/新参数立刻生效；
                    // 其余路径（扫描、窗口回调）永不重建，避免动画被打断
                    // 只同步参数，不重建：重建会让动画回到满天星第一帧（看起来就是"卡住"）
                    if (!isPluginMode()) {
                        new Handler(Looper.getMainLooper()).postDelayed(
                                () -> scanExistingRootsQuiet(c), 50L);
                    }
                    boolean wantBurst = intent.getExtras() != null
                            && intent.getExtras().getBoolean(ProbeConfig.KEY_BURST, false);
                    // 点击“重播聚合动画”时若当前没有存活的 AOD 层（比如亮屏状态下点击），
                    // 清除入场记忆，保证下一次息屏一定重新播放一次满天星散开
                    if (wantBurst) {
                        AodEffectView.resetIntroMemory();
                    }
                    // 统一走 applyConfigToLayers：类型不符原地换层，显隐跟随屏幕状态
                    applyConfigToLayers(wantBurst);
                    HookReport.log(sModule, "config_applied",
                            "mode=" + ProbeConfig.mode() + " text=" + ProbeConfig.text()
                                    + " color=#" + Integer.toHexString(ProbeConfig.color())
                                    + " burst=" + wantBurst + " aodBurst=" + ProbeConfig.aodBurst());
                    HookReport.report(c.getApplicationContext(), sPkg,
                            wantBurst ? "burst_received" : "config_applied",
                            "mode=" + ProbeConfig.mode() + " aodBurst=" + ProbeConfig.aodBurst());
                }
            }, filter, receiverFlags());
            receiverRegistered = true;
        } catch (Throwable ignored) {
        }
    }

    /**
     * API 33+ 动态注册必须显式声明导出性：配置广播由模块 App 跨进程发来，
     * 只能选 RECEIVER_EXPORTED，action 已用包名限定，且只解析颜色/开关几个整型。
     */
    private static int receiverFlags() {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                return Context.RECEIVER_EXPORTED;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private static Context appContext(ClassLoader cl) {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread", false, cl);
            Method current = at.getMethod("currentApplication");
            Object app = current.invoke(null);
            if (app instanceof Context) return (Context) app;
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ---------------- 熔断 ----------------

    private interface Action {
        void run() throws Throwable;
    }

    private static void guard(Action action, XposedModule module) {
        if (fuseBlown) return;
        try {
            action.run();
            failures = 0;
        } catch (Throwable t) {
            failures++;
            HookReport.log(module, "hook_callback_failed", "count=" + failures + " " + t);
            if (failures >= MAX_FAILURES) {
                fuseBlown = true;
                HookReport.log(module, "fuse_blown", "consecutive failures=" + failures);
                HookReport.report(null, sPkg, "fuse_blown",
                        "consecutive failures=" + failures);
            }
        }
    }
}
