package com.autojs6.studio.config

/**
 * Studio 自身包名的唯一来源。
 *
 * 采集 / 识别目标 App 时要排除「前台就是 Studio 自己」的情况，否则会把 Studio 当成被自动化的
 * 目标写进脚本（例如生成 `launchPackage("com.autojs6.studio")`，脚本运行后去启动 Studio）。
 *
 * debug 与 release 不再区分 applicationId（见 `androidApp/build.gradle.kts`），只有这一个包名。
 * 全仓判断统一走 [isStudio]，并由 `tools/audit.py` 挡住新增的硬编码。
 */
object StudioAppIds {
    /** Studio 的 applicationId（debug 与 release 相同）。 */
    const val RELEASE = "com.autojs6.studio"

    /** 全部属于 Studio 自身的包名。 */
    val ALL: Set<String> = setOf(RELEASE)

    /** 该包名是否就是 Studio 自己。 */
    fun isStudio(pkg: String): Boolean = pkg in ALL
}
