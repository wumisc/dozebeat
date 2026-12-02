package io.github.wumisc.dozebeat

import android.app.Application
import io.github.wumisc.dozebeat.service.HostRegistry
import io.github.wumisc.dozebeat.service.ModuleServiceBridge

/**
 * 进程入口：尽早注册 libxposed 服务监听。
 * 框架会在模块 App 启动时把 XposedService 发过来，设置页随后就能查询
 * 作用域 / 运行目标 / 热重载能力（API102 起不再注入模块自身进程）。
 */
class DozeBeatApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ModuleServiceBridge.init(this)
        HostRegistry.init(this)
    }
}