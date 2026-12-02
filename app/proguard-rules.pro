# DozeBeat R8 规则（API102 模块）
# 名字会被框架按字符串加载：java_init.list 里的入口类绝不能改名
-keep class io.github.wumisc.dozebeat.DozeBeatModule { *; }
-keep class io.github.wumisc.dozebeat.xposed.** { *; }
-keep class io.github.wumisc.dozebeat.effect.** { *; }
-keep class io.github.wumisc.dozebeat.core.** { *; }
-keep class io.github.wumisc.dozebeat.service.** { *; }
-keep class io.github.wumisc.dozebeat.rootbridge.** { *; }
-keep class io.github.wumisc.dozebeat.probe.** { *; }

# 框架侧（运行时由 LSPosed 提供，编译期 compileOnly）
-keep class io.github.libxposed.** { *; }
-dontwarn io.github.libxposed.**

# 反射/服务注册需要保留的元信息
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-keepclassmembers class * implements io.github.libxposed.api.XposedModule { *; }
