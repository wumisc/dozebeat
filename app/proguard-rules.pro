# M0 不混淆；以下 keep 规则为后续开启混淆预留。
-keep class io.github.wumisc.dozebeat.XposedInit { *; }
-keep class io.github.wumisc.dozebeat.ModuleStatus { *; }
-keep class io.github.wumisc.dozebeat.xposed.** { *; }
-keep class io.github.wumisc.dozebeat.core.** { *; }