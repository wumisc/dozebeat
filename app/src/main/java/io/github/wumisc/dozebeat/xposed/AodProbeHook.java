package io.github.wumisc.dozebeat.xposed;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.PowerManager;
import android.service.dreams.DreamService;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import io.github.wumisc.dozebeat.core.AodKeyCatalog;
import io.github.wumisc.dozebeat.core.CandidateClasses;
import io.github.wumisc.dozebeat.core.RomId;

/**
 * M0 探针 hook：验证"能不能把一层 View 稳定挂进 AOD 宿主窗口"。
 *
 * 三条注入策略并行，互为兜底：
 *  S1 DreamService 生命周期（AOSP DozeService 基线路径）；
 *  S2 WindowManagerGlobal.addView 捕获（独立 AOD 应用 / 关键词命中的窗口）；
 *  S3 候选类扫描（只记录命中，不 hook，为 M1 固化适配器收集证据）。
 *
 * 安全边界：
 *  - 测试层是宿主窗口的子 View，不新建窗口、不动 WindowManager.LayoutParams；
 *  - 不可触摸 / 不可聚焦 / 不进无障碍树；
 *  - 亮屏（SCREEN_ON）立即隐藏，息屏恢复；宿主窗口移除时随之消失；
 *  - 连续失败熔断：探针绝不允许把 SystemUI 拖进重启循环。
 */
public final class AodProbeHook {

    private static final String SYSTEMUI = "com.android.systemui";
    private static final int MAX_FAILURES = 8;

    private static int failures = 0;
    private static boolean fuseBlown = false;
    private static boolean screenReceiverRegistered = false;
    private static final List<WeakReference<TestLayerView>> LAYERS = new ArrayList<>();

    private AodProbeHook() { }

    public static void install(XC_LoadPackage.LoadPackageParam lpparam) {
        final String pkg = lpparam.packageName;
        final ClassLoader cl = lpparam.classLoader;
        HookReporter.report(pkg, "module_loaded", "cl=" + cl);

        RomId rom = detectRom();
        HookReporter.report(pkg, "rom_detected", rom.getId() + " / " + rom.getDisplayName());

        scanCandidateClasses(pkg, cl, rom);
        hookDreamLifecycle(pkg, cl);
        hookWindowManager(pkg, cl);
    }

    // ---------------- ROM 识别（复用 core 纯逻辑） ----------------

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

    private static void scanCandidateClasses(String pkg, ClassLoader cl, RomId rom) {
        try {
            StringBuilder hit = new StringBuilder();
            StringBuilder miss = new StringBuilder();
            for (String name : CandidateClasses.INSTANCE.forRom(rom)) {
                boolean found = XposedHelpers.findClassIfExists(name, cl) != null;
                (found ? hit : miss).append(name).append(';');
            }
            HookReporter.report(pkg, "class_scan", "hit=[" + hit + "] miss=[" + miss + "]");
        } catch (Throwable t) {
            HookReporter.report(pkg, "class_scan_failed", String.valueOf(t));
        }
    }

    // ---------------- S1 DreamService 生命周期 ----------------

    private static void hookDreamLifecycle(String pkg, ClassLoader cl) {
        try {
            Class<?> dream = XposedHelpers.findClass("android.service.dreams.DreamService", cl);
            XposedHelpers.findAndHookMethod(dream, "onDreamingStarted", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    guard(() -> {
                        DreamService ds = (DreamService) param.thisObject;
                        View decor = ds.getWindow().getDecorView();
                        attach(decor, "dream:" + ds.getClass().getName());
                    });
                }
            });
            XposedHelpers.findAndHookMethod(dream, "onDreamingStopped", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    guard(() -> {
                        DreamService ds = (DreamService) param.thisObject;
                        detach(ds.getWindow().getDecorView(), "dream_stopped");
                    });
                }
            });
            HookReporter.report(pkg, "hook_installed", "DreamService lifecycle");
        } catch (Throwable t) {
            // DreamService 不可 hook 不致命：S2 仍然兜底
            HookReporter.report(pkg, "hook_skip", "DreamService: " + t);
        }
    }

    // ---------------- S2 WindowManagerGlobal 捕获 ----------------

    private static void hookWindowManager(String pkg, ClassLoader cl) {
        try {
            Class<?> wmg = XposedHelpers.findClass("android.view.WindowManagerGlobal", cl);
            final boolean dedicatedAodHost = !SYSTEMUI.equals(pkg);

            XposedBridge.hookAllMethods(wmg, "addView", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    guard(() -> {
                        if (param.args == null || param.args.length < 2) return;
                        if (!(param.args[0] instanceof View)) return;
                        View root = (View) param.args[0];
                        String title = "";
                        int type = -1;
                        if (param.args[1] instanceof WindowManager.LayoutParams) {
                            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) param.args[1];
                            title = String.valueOf(lp.getTitle());
                            type = lp.type;
                        }
                        String desc = (title + " " + root.getClass().getName()).toLowerCase();
                        boolean keyword = false;
                        for (String k : CandidateClasses.INSTANCE.getWindowKeywords()) {
                            if (desc.contains(k)) { keyword = true; break; }
                        }
                        if (!dedicatedAodHost && !keyword) return; // SystemUI 普通窗口不碰
                        HookReporter.report(pkg, "window_added",
                                "type=" + type + " title=" + title + " root=" + root.getClass().getName());
                        attach(root, "wm_addView");
                    });
                }
            });

            XposedBridge.hookAllMethods(wmg, "removeView", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    guard(() -> {
                        if (param.args == null || param.args.length < 1) return;
                        if (!(param.args[0] instanceof View)) return;
                        View root = (View) param.args[0];
                        if (root.findViewWithTag(TestLayerView.TAG_MARK) != null) {
                            detach(root, "wm_removeView");
                        }
                    });
                }
            });
            HookReporter.report(pkg, "hook_installed", "WindowManagerGlobal addView/removeView");
        } catch (Throwable t) {
            HookReporter.report(pkg, "hook_skip", "WindowManagerGlobal: " + t);
        }
    }

    // ---------------- 测试层挂载 / 摘除 ----------------

    private static void attach(View rootView, String source) {
        if (fuseBlown || !(rootView instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) rootView;
        if (root.findViewWithTag(TestLayerView.TAG_MARK) != null) return; // 幂等

        Context ctx = root.getContext();
        TestLayerView layer = new TestLayerView(ctx);
        ViewGroup.LayoutParams lp;
        if (root instanceof FrameLayout) {
            lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1, Gravity.TOP);
        } else {
            lp = new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        }
        layer.setVisibility(isScreenOn(ctx) ? View.GONE : View.VISIBLE);
        root.addView(layer, lp);
        LAYERS.add(new WeakReference<>(layer));
        registerScreenReceiver(ctx);
        HookReporter.report(processOf(ctx), "attach",
                "source=" + source + " root=" + root.getClass().getName()
                        + " children=" + root.getChildCount());
    }

    private static void detach(View rootView, String reason) {
        if (!(rootView instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) rootView;
        View layer = root.findViewWithTag(TestLayerView.TAG_MARK);
        if (layer == null) return;
        root.removeView(layer);
        HookReporter.report(processOf(root.getContext()), "detach",
                "reason=" + reason + " root=" + root.getClass().getName());
    }

    private static boolean isScreenOn(Context ctx) {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Service.POWER_SERVICE);
            return pm != null && pm.isInteractive();
        } catch (Throwable t) {
            return true; // 拿不到状态时按亮屏处理：宁可不显示，不可残影
        }
    }

    private static String processOf(Context ctx) {
        try {
            return ctx.getPackageName();
        } catch (Throwable t) {
            return "?";
        }
    }

    /** 亮屏隐藏 / 息屏恢复：兜住宿主自身不做窗口回收的 ROM */
    private static void registerScreenReceiver(Context ctx) {
        if (screenReceiverRegistered) return;
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            ctx.getApplicationContext().registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    boolean on = Intent.ACTION_SCREEN_ON.equals(intent.getAction());
                    for (WeakReference<TestLayerView> ref : LAYERS) {
                        TestLayerView v = ref.get();
                        if (v != null) v.setVisibility(on ? View.GONE : View.VISIBLE);
                    }
                }
            }, filter);
            screenReceiverRegistered = true;
        } catch (Throwable ignored) {
            // 注册失败仅损失兜底隐藏；宿主窗口回收仍是主路径
        }
    }

    // ---------------- 熔断 ----------------

    private interface Action {
        void run() throws Throwable;
    }

    /** 每个 hook 回调的统一护栏：异常不上抛，连续失败即熔断 */
    private static void guard(Action action) {
        if (fuseBlown) return;
        try {
            action.run();
            failures = 0;
        } catch (Throwable t) {
            failures++;
            try {
                XposedBridge.log("[DozeBeat] hook callback failed (" + failures + "): " + t);
            } catch (Throwable ignored) {
            }
            if (failures >= MAX_FAILURES) {
                fuseBlown = true;
                HookReporter.report("?", "fuse_blown",
                        "consecutive failures=" + failures + ", probe disabled in this process");
            }
        }
    }
}