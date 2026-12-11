package com.autojs6.studio.config

/**
 * Android `versionCode` 的推导口径：`major * 10000 + minor * 100 + patch`。
 *
 * `versionName` 只有一个来源（`gradle.properties` 的版本号），`versionCode` 也应由它唯一推导，
 * 不再手改。历史 versionCode 是 2…8 的手写常量，改为本口径后 1.0.7 → 10007，远大于历史最大值，
 * 单调递增，用户能正常覆盖升级。
 *
 * `androidApp/build.gradle.kts` 是 Kotlin DSL，构建脚本不能直接引用本文件，所以那边有一份
 * **同口径**的 `versionCodeOf(...)`；`tools/audit.py` 会核对两处公式与版本号格式，防止漂移。
 * 本函数供 `:shared:jvmTest` 锁定语义。
 */
object VersionCode {
    /**
     * 把 `x.y.z` 版本号转成 versionCode。
     *
     * 每段必须在 0..99：这样 `major*10000 + minor*100 + patch` 不会与相邻版本撞号。
     * 非法输入直接抛 [IllegalArgumentException]，让构建/测试当场失败，而不是悄悄回退。
     */
    fun of(version: String): Int {
        val parts = version.trim().split(".")
        require(parts.size == 3) { "版本号必须形如 x.y.z：\"$version\"" }
        val major = parts[0].toIntOrNull()
        val minor = parts[1].toIntOrNull()
        val patch = parts[2].toIntOrNull()
        require(major != null && minor != null && patch != null) { "版本号各段必须是数字：\"$version\"" }
        require(major in 0..99 && minor in 0..99 && patch in 0..99) {
            "版本号每段必须在 0..99：\"$version\""
        }
        return major * 10000 + minor * 100 + patch
    }
}
