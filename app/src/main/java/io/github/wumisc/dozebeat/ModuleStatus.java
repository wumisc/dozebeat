package io.github.wumisc.dozebeat;

/**
 * 模块激活自检：XposedInit 在模块自身进程里把 active 置 true，
 * 设置页据此显示"LSPosed 已激活"。未激活时恒为 false。
 */
public final class ModuleStatus {
    public static volatile boolean active = false;

    private ModuleStatus() { }
}