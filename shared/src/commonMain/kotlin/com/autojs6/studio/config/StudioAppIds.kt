package com.autojs6.studio.config

/**
 * Studio 自身包名的唯一来源。
 *
 * 采集 / 识别目标 App 时要排除「前台就是 Studio 自己」的情况，否则会把 Studio 当成被自动化的
 * 目标写进脚本（例如生成 `launchPackage("com.autojs6.studio.debug")`，脚本运行后去启动 Studio）。
 *
 * debug 构建的 applicationId 带 `.debug` 后缀（见 `androidApp/build.gradle.kts`），所以判断必须是
 * 集合而不是单个字面量。历史上有 10 处散落的 `"com.autojs6.studio"` 比较，加变体时漏改一处就会
 * 让 debug 版误判；现在统一走 [isStudio]，并由 `tools/audit.py` 挡住新增的硬编码。
 */
object StudioAppIds {
    /** 正式版 applicationId。 */
    const val RELEASE = "com.autojs6.studio"

    /** debug 构建的 applicationId：正式版 + `applicationIdSuffix ".debug"`。 */
    const val DEBUG = "com.autojs6.studio.debug"

    /** 全部属于 Studio 自身的包名。 */
    val ALL: Set<String> = setOf(RELEASE, DEBUG)

    /** 该包名是否就是 Studio 自己（正式版或 debug 版）。 */
    fun isStudio(pkg: String): Boolean = pkg in ALL
}
