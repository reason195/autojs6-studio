package com.autojs6.studio.android

import com.autojs6.studio.ui.StudioState

/**
 * 进程内共享当前 StudioState。
 *
 * 悬浮控制条跑在同一个进程的前台服务里，需要和 Activity 用同一份状态：
 * 桥接地址、令牌、忙碌标志都在 StudioState 上，另建一份就得重复读配置、还会两边打架。
 * Activity 创建时登记、销毁时撤销；没有登记时悬浮条直接不显示。
 */
object StudioRuntime {
    @Volatile
    var state: StudioState? = null
}
