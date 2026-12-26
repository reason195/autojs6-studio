package com.autojs6.studio.diagnose

import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue
import com.autojs6.studio.model.Project
import com.autojs6.studio.model.TreeOps
import com.autojs6.studio.model.newBlock
import com.autojs6.studio.picker.NodeSelectorEngine
import com.autojs6.studio.runtime.RunLogMarkers
import com.autojs6.studio.runtime.RunResult

enum class Level { ERROR, WARN, INFO }

enum class QuickFixKind {
    PREPEND_AUTO_WAIT,
    APPEND_KIT_FINISH,
    PREPEND_KIT_BOOT,
    MOVE_KIT_BOOT_FIRST,
    ADD_LOOP_SLEEP,
    FIX_SLEEP_ZERO,
    CAP_SLEEP_MAX,
    FIX_WAIT_TIMEOUT,
    FIX_KIT_WAIT_TIMEOUT,
    CAP_WHILE_MAX,
    FIX_RAWJS_CONST_REASSIGN,
    UPGRADE_RAW_GESTURE_TO_KIT,
    INSERT_KIT_WAIT_COUNTDOWN,
    FIX_INVALID_COMPASS
}

data class QuickFix(
    val kind: QuickFixKind,
    val label: String,
    val targetBlockId: String? = null,
    val detail: String = ""
)

data class DiagSummary(
    val total: Int,
    val errors: Int,
    val warns: Int,
    val infos: Int,
    val fixable: Int
) {
    val healthy: Boolean get() = errors == 0 && warns == 0
    val headline: String get() = when {
        total == 0 -> "脚本健康 · 暂未发现问题"
        errors == 0 && warns == 0 -> "基本健康 · $infos 项参考建议"
        else -> buildString {
            if (errors > 0) append("$errors 项错误")
            if (warns > 0) {
                if (isNotEmpty()) append(" · ")
                append("$warns 项建议")
            }
            if (fixable > 0) append(" · $fixable 项可一键修复")
        }
    }
}

data class Issue(
    val level: Level,
    val title: String,
    val hint: String = "",
    val loc: String = "",
    val blockId: String? = null,
    val ruleId: String = "",
    val plainReason: String = "",
    val quickFix: QuickFix? = null
) {
    val canAutoFix: Boolean get() = quickFix != null
}

/** Static rules + run-log replay, ported from the web `diagnose.js`. */
object Diagnose {

    private val containerTypes = setOf(
        "if", "forRange", "forOf", "whileGuard", "tryCatch", "funcDef", "threadStart", "retry",
        "flowWhenPresent", "flowRepeatUntil"
    )
    private val uiTypes = setOf(
        "clickNode", "longClickNode", "setTextNode", "waitText", "scrollNode", "nodeTextVar", "existsVar",
        "flowWhenPresent", "flowRepeatUntil",
        "smartClick", "clickIfExists", "clickAny", "scrollUntil", "typeInto", "dismissPopups",
        "waitForStable", "waitForGone", "backUntil", "toggleNode", "selectClick"
    )

    val identifierParams: Map<String, List<String>> = mapOf(
        "varSet" to listOf("name"), "varAssign" to listOf("name"),
        "funcDef" to listOf("name"), "funcCall" to listOf("name"),
        "forRange" to listOf("i"), "forOf" to listOf("item"),
        "tryCatch" to listOf("err"),
        "currentPkgVar" to listOf("name"), "clipGet" to listOf("name"),
        "shellCmd" to listOf("var"), "nodeTextVar" to listOf("var"), "existsVar" to listOf("var"),
        "scrollUntil" to listOf("var"),
        "findImage" to listOf("var"), "findColor" to listOf("var"), "findMultiColors" to listOf("var"),
        "ocrText" to listOf("var"), "ocrSelect" to listOf("var"), "barcodeDetect" to listOf("var"), "yoloDetect" to listOf("var"),
        "panguSpace" to listOf("var"),
        "filesRead" to listOf("var"),
        "filesExistsVar" to listOf("var"), "storageGet" to listOf("var"),
        "httpGet" to listOf("var"), "httpPostJson" to listOf("var"),
        "timerStart" to listOf("var"), "timerLap" to listOf("var")
    )

    /** Params pasted into a function signature as a comma-separated identifier list. */
    val identifierListParams: Map<String, List<String>> = mapOf("funcDef" to listOf("args"))

    /** 坐标积木的 (x, y) 参数对，见 Catalog 的 coordClick / swipe / kitSwipe。 */
    private val coordParams = listOf("x1" to "y1", "x2" to "y2")
        .let { ends -> mapOf("coordClick" to listOf("x" to "y"), "swipe" to ends, "kitSwipe" to ends) }

    private data class Item(val b: Block, val scope: String, val index: Int, val ancestors: List<Block>)

    private fun collect(project: Project): List<Item> {
        val items = mutableListOf<Item>()
        fun walk(list: List<Block>, scope: String, ancestors: List<Block>) {
            list.forEachIndexed { i, b ->
                items += Item(b, scope, i + 1, ancestors)
                b.children.forEach { (_, kids) -> walk(kids, scope, ancestors + b) }
            }
        }
        walk(project.root.children["body"].orEmpty(), "主程序", emptyList())
        project.modules.forEach { m -> walk(m.children["body"].orEmpty(), "模块「${m.name}」", emptyList()) }
        return items
    }

    fun scan(project: Project): List<Issue> = scan(project, deviceInfo = null)

    fun scan(project: Project, deviceInfo: DeviceInfo?): List<Issue> {
        val issues = mutableListOf<Issue>()
        val items = collect(project)
        val pluginStatusMap = deviceInfo?.plugins.orEmpty().associateBy { it.id.lowercase() }

        fun add(
            level: Level,
            title: String,
            hint: String = "",
            it: Item? = null,
            ruleId: String = "",
            plainReason: String = "",
            quickFix: QuickFix? = null
        ) {
            issues += Issue(
                level = level,
                title = title,
                hint = hint,
                loc = it?.let { "${it.scope} · 第 ${it.index} 块" } ?: "项目",
                blockId = it?.b?.id,
                ruleId = ruleId,
                plainReason = plainReason,
                quickFix = quickFix
            )
        }


        /** 与 AutoJs6 内置名字同名（生成的 `text(…)` 会调到用户的值上）；生成时仍会保留，但会遮蔽同名 API。 */
        fun warnShadow(ident: String, kind: String, item: Item? = null) =
            AutoJs6Globals.reservedKind(ident)?.let { add(AutoJs6Globals.levelFor(ident), "$kind $ident $it", AutoJs6Globals.hintFor(ident), item, ruleId = "shadow_builtin") }

        if (project.root.children["body"].isNullOrEmpty()) {
            add(
                Level.INFO,
                "主程序还是空的",
                "点积木栏里的积木加入画布，或从「快速开始 / 浏览官方示例」载入真机流程",
                ruleId = "empty_main",
                plainReason = "画布里还没有任何动作积木，点左侧积木加入画布，或载入一个官方示例就能开始。"
            )
        }

        val firstUi = items.firstOrNull { it.b.type in uiTypes }
        val scopeHasFunc = firstUi != null && items.any { it.scope == firstUi.scope && it.b.type == "funcDef" }
        // 等待只有写在顶层、且排在第一个 UI 操作之前才算数：嵌在 if 里可能不执行，排在后面等于没等，
        // 写在别的模块里也管不到这里。模块由主程序调用，所以主程序顶层的等待同样覆盖模块里的 UI 操作。
        val uiTop = firstUi?.let { u -> u.ancestors.firstOrNull()?.let { a -> items.first { it.b === a }.index } ?: u.index }
        val hasAutoWait = firstUi != null && items.any { w ->
            w.b.type == "autoWait" && w.ancestors.isEmpty() &&
                (if (w.scope == firstUi.scope) w.index < uiTop!! else w.scope == "主程序")
        }
        if (firstUi != null && !hasAutoWait && !scopeHasFunc) {
            add(
                Level.WARN,
                "UI 操作前没有 auto.waitFor()",
                "无障碍服务未就绪时选择器会全部落空；在主程序开头加一块「等待无障碍服务就绪」",
                firstUi,
                ruleId = "missing_auto_wait",
                plainReason = "手机无障碍服务还没准备好就开始找按钮，很容易点空或直接失败。",
                quickFix = QuickFix(QuickFixKind.PREPEND_AUTO_WAIT, "开头补上等待就绪")
            )
        }

        // L11: these params are pasted into the script as JS identifiers (`let <var> = …`,
        // `function <name>()`). A space, a dash or a leading digit is a SyntaxError that stops
        // the whole script, so flag it here instead of letting the run fail.
        items.forEach { it ->
            identifierParams[it.b.type]?.forEach { key ->
                val v = it.b.params[key]?.asText().orEmpty().trim()
                if (v.isNotEmpty() && !isJsIdentifier(v)) {
                    add(Level.ERROR, "名称不是合法标识符：$v",
                        "只能用字母、数字、_ 和 $，且不能以数字开头，也不能是 JS 关键字（如 let、if）", it)
                }
            }
            identifierListParams[it.b.type]?.forEach { key ->
                val v = it.b.params[key]?.asText().orEmpty()
                if (!isJsIdentifierList(v)) {
                    add(Level.ERROR, "参数列表不合法：$v",
                        "用英文逗号分隔的变量名，如 a, b；不合法的项生成代码时会被丢弃", it)
                }
            }
        }

        // 坐标积木：负数一定落在屏幕外（ERROR）；连着真机、知道分辨率时，横竖屏都放不下的给 WARN。
        // 参数写成表达式（如 device.width / 2）时无法静态判断，跳过。
        val sw = deviceInfo?.screenWidth ?: 0
        val sh = deviceInfo?.screenHeight ?: 0
        fun fits(x: Double, y: Double, w: Int, h: Int) = x < w && y < h
        items.forEach { it ->
            coordParams[it.b.type]?.forEach { (kx, ky) ->
                val x = it.b.params[kx]?.asNumber(Double.NaN) ?: Double.NaN
                val y = it.b.params[ky]?.asNumber(Double.NaN) ?: Double.NaN
                val pt = "($kx, $ky) = (${if (x.isNaN()) "?" else x.toLong()}, ${if (y.isNaN()) "?" else y.toLong()})"
                if (x < 0 || y < 0) {
                    add(Level.ERROR, "坐标为负数 $pt", "屏幕坐标从左上角 (0, 0) 起算，负数会点到屏幕外", it,
                        ruleId = "coord_negative", plainReason = "坐标是负数，手指会落在屏幕外面，这一步不会生效。")
                } else if (sw > 0 && sh > 0 && !x.isNaN() && !y.isNaN() && !fits(x, y, sw, sh) && !fits(x, y, sh, sw)) {
                    add(Level.WARN, "坐标超出屏幕 $pt", "当前设备分辨率 ${sw}x$sh（坐标最大到宽高减 1），请改小或改用控件定位", it,
                        ruleId = "coord_off_screen", plainReason = "坐标比这台手机的屏幕还大，点不到任何东西。")
                }
            }
        }

        items.forEach { it ->
            val b = it.b
            fun s(key: String) = b.params[key]?.asText().orEmpty()
            fun n(key: String) = b.params[key]?.asNumber() ?: 0.0
            fun hasAncestor(type: String) = it.ancestors.any { a -> a.type == type }

            when (b.type) {
                "clickNode", "longClickNode", "setTextNode" -> {
                    if (s("value").isBlank() && s("expr").isBlank()) {
                        add(Level.ERROR, "控件定位值为空", "空值会匹配到意外节点；填写文本 / desc / id", it)
                    }
                    if (b.type == "clickNode") {
                        val cp = s("compass").trim()
                        if (cp.isNotEmpty() && !NodeSelectorEngine.isValidCompass(cp)) {
                            add(
                                Level.ERROR,
                                "罗盘相对路径语法无效：$cp",
                                "AutoJs6 compass 只支持 pN（父级）、cN（子级）、s>N/s<N（兄弟）与 kN（可点父级），段间不能加多余 \">\"",
                                it,
                                ruleId = "invalid_compass",
                                plainReason = "控件相对路径写法有语法错误，真机执行时会报错或点不中。",
                                quickFix = QuickFix(QuickFixKind.FIX_INVALID_COMPASS, "自动修正相对路径", b.id, cp)
                            )
                        }
                    }
                }
                "waitText" -> if (n("timeout") <= 0) {
                    add(
                        Level.WARN,
                        "等待控件未设置超时",
                        "超时为 0 会立即返回，容易误判「控件已出现」",
                        it,
                        ruleId = "wait_text_no_timeout",
                        plainReason = "没有设置最多等多久，按钮还没刷出来就会直接跳过，容易点空。",
                        quickFix = QuickFix(QuickFixKind.FIX_WAIT_TIMEOUT, "设为 8 秒超时", b.id)
                    )
                }
                "sleep" -> {
                    val ms = n("ms")
                    if (ms <= 0) add(
                        Level.WARN,
                        "sleep(0) 无实际等待",
                        "改为 300~1500ms，或改用控件等待",
                        it,
                        ruleId = "sleep_zero",
                        plainReason = "等待时间填 0 等于完全没停顿，页面还没反应过来就会执行下一步。",
                        quickFix = QuickFix(QuickFixKind.FIX_SLEEP_ZERO, "改为等待 500ms", b.id)
                    )
                    else if (ms > 30000) add(
                        Level.WARN,
                        "单次等待超过 30 秒",
                        "长等待会拖慢整条流程，建议拆成「轮询 + 短 sleep」",
                        it,
                        ruleId = "sleep_too_long",
                        plainReason = "一次硬等超过半分钟会让脚本看起来像卡死，也会拖慢整体效率。",
                        quickFix = QuickFix(QuickFixKind.CAP_SLEEP_MAX, "缩短为 15 秒", b.id)
                    )
                    if (ms >= 3000 && hasAncestor("forRange")) {
                        add(Level.INFO, "循环内有 3 秒以上等待", "总耗时会乘上循环次数，注意超时", it, ruleId = "loop_long_sleep")
                    }
                }
                "whileGuard" -> if (n("max") > 50) {
                    add(
                        Level.WARN,
                        "循环上限过大",
                        "上限过大会让脚本长时间挂住，建议 ≤ 30",
                        it,
                        ruleId = "while_max_too_high",
                        plainReason = "重复次数上限设得太高，一旦条件没满足，脚本会一直空转很久。",
                        quickFix = QuickFix(QuickFixKind.CAP_WHILE_MAX, "上限调为 30 轮", b.id)
                    )
                }
                "funcCall" -> if (s("name").isBlank()) add(Level.ERROR, "函数名为空", "填上要调用的函数名", it)
                "moduleCall" -> if (s("module").isBlank()) add(Level.ERROR, "未选择模块", "在参数里选择一个「我的模块」", it)
                "varSet", "varAssign" -> if (s("name").isBlank()) add(Level.ERROR, "变量名为空", "补一个合法标识符", it)
                "httpGet", "httpPostJson" -> if (!hasAncestor("tryCatch") && !hasAncestor("retry")) {
                    add(Level.WARN, "网络请求没有异常保护", "用「尝试/捕获」或「重试」包住，避免断网直接终止脚本", it)
                }
                "kitOpenDeepLink" -> {
                    if (s("url").isBlank()) {
                        add(Level.ERROR, "深链地址为空", "请填写 openapp.jdmobile:// 或 https:// 活动深链", it)
                    }
                }
                "kitBoot" -> {
                    if (s("pkg").isBlank()) {
                        add(Level.ERROR, "护栏目标包名为空", "请填写目标应用包名（如 com.jingdong.app.mall）", it)
                    }
                    // N-L9：kitBoot 放在模块/函数/子线程里都会让 $kit 变成局部变量，
                    // 主程序里的 kit 积木就找不到它（运行时 ReferenceError）。
                    val nested = it.ancestors.any { a -> a.type == "funcDef" || a.type == "threadStart" }
                    if (it.scope != "主程序") {
                        add(Level.ERROR, "kitBoot 不能放在模块内", "\$kit 变量必须在主程序作用域声明，否则其他积木访问不到", it)
                    } else if (nested) {
                        add(Level.ERROR, "kitBoot 不能放在函数/子线程内", "把护栏初始化放到主程序最外层，否则 \$kit 只在函数内部可见", it)
                    }
                }
                "kitWaitFor", "kitClick" -> {
                    if (s("value").isBlank()) {
                        add(Level.ERROR, "护栏控件定位值为空", "空值无法定位目标节点；请填写要匹配的文本 / desc / id", it)
                    }
                    if (b.type == "kitWaitFor" && n("timeoutMs") <= 0) {
                        add(
                            Level.WARN,
                            "护栏等待超时未设置",
                            "建议设置为 5000~15000 毫秒",
                            it,
                            ruleId = "kit_wait_no_timeout",
                            plainReason = "没设等待时间，画面稍慢一步就会直接判定失败。",
                            quickFix = QuickFix(QuickFixKind.FIX_KIT_WAIT_TIMEOUT, "设为 10 秒超时", b.id)
                        )
                    }
                    // N-L9：match="regex" 时检查正则能否编译
                    if (s("match") == "regex" && s("value").isNotBlank()) {
                        runCatching { Regex(s("value")) }.onFailure { _ ->
                            add(Level.ERROR, "正则表达式无效：${s("value")}", "请修复正则语法，或改用「包含/精确等于」模式", it)
                        }
                    }
                    if (b.type == "kitClick") {
                        val cp = s("compass").trim()
                        if (cp.isNotEmpty() && !NodeSelectorEngine.isValidCompass(cp)) {
                            add(
                                Level.ERROR,
                                "罗盘相对路径语法无效：$cp",
                                "AutoJs6 compass 只支持 pN（父级）、cN（子级）、s>N/s<N（兄弟）与 kN（可点父级），段间不能加多余 \">\"",
                                it,
                                ruleId = "invalid_compass",
                                plainReason = "控件相对路径写法有语法错误，真机执行时会报错或退化为坐标点击。",
                                quickFix = QuickFix(QuickFixKind.FIX_INVALID_COMPASS, "自动修正相对路径", b.id, cp)
                            )
                        } else if (cp == "k") {
                            add(
                                Level.INFO,
                                "compass=\"k\" 原生仅向上查 1 级父节点",
                                "AutoJs6 6.8+ 中 k 等价于 k1；深层卡片建议改为 k4/k5 或精确 pN（护栏运行时已内置 6 层兜底）",
                                it,
                                ruleId = "compass_bare_k",
                                plainReason = "裸写 k 在新版 AutoJs6 只会往上找一层，改成 k4/k5 或精确 pN 更稳。"
                            )
                        }
                    }
                }
                "rawJs" -> {
                    val rawCode = s("code")
                    if (rawCode.isNotBlank()) {
                        val stripped = stripJsCommentsAndStrings(rawCode)
                        // 6.8.0+ Rhino 严格对齐 ECMAScript 规范：const 变量重新赋值将直接抛出 TypeError
                        val constNames = constDeclRe.findAll(stripped).map { it.groupValues[1] }.toSet()
                        constNames.forEach { cname ->
                            val esc = Regex.escape(cname)
                            // 排除 `==`、`===` 与箭头函数 `=>`，覆盖 `=`、复合赋值及前后置 `++`/`--`
                            val assignRe = Regex("""(?<!\.)\b$esc\s*(?:=(?![=>])|[+\-*/%&|^]=|\*\*=?|<<=|>>=|>>>=|\?\?=|\+\+|--)""")
                            val prefixIncRe = Regex("""(?:\+\+|--)\s*$esc\b""")
                            // 去除自身的 `const cname =` 声明再检测后续赋值
                            val withoutDecl = stripped.replace(Regex("""(?:^|[;{(\s])const\s+$esc\s*="""), " ")
                            if (assignRe.containsMatchIn(withoutDecl) || prefixIncRe.containsMatchIn(withoutDecl)) {
                                add(
                                    Level.WARN,
                                    "const 变量「$cname」疑似被重新赋值",
                                    "AutoJs6 6.8.0+ Rhino 已遵循标准 ES 规范，对 const 重新赋值会直接抛出 TypeError；请改为 let",
                                    it,
                                    ruleId = "rawjs_const_reassign",
                                    plainReason = "这个变量用 const 定义后又改了值，手机端新版引擎会直接报错中断。",
                                    quickFix = QuickFix(QuickFixKind.FIX_RAWJS_CONST_REASSIGN, "把 const $cname 改为 let", b.id, cname)
                                )
                            }
                        }
                        if (pluginStatusMap.isNotEmpty()) rawJsPluginCalls.forEach { (key, re, title, hint) ->
                            val missing = if (key == "yolo") isYoloPluginMissing(pluginStatusMap) else pluginStatusMap[key]?.available == false
                            if (missing && re.containsMatchIn(stripped)) add(Level.WARN, title, hint, it)
                        }
                    }
                }
                "ocrText", "ocrSelect" -> {
                    if (pluginStatusMap["ocr"]?.available == false) {
                        add(Level.WARN, "真机未安装 OCR 插件", "AutoJs6 6.8+ 起 OCR 已插件化；请在手机「插件中心」安装 ML Kit / Paddle / Rapid OCR 插件", it)
                    }
                }
                "findImage", "findColor", "findMultiColors" -> {
                    if (pluginStatusMap["opencv"]?.available == false) {
                        add(Level.WARN, "真机未安装 OpenCV 插件", "AutoJs6 6.8+ 起找图/找色依赖 OpenCV 插件；请在手机「插件中心」安装", it)
                    }
                }
                "barcodeDetect" -> {
                    if (pluginStatusMap["barcode"]?.available == false) {
                        add(Level.WARN, "真机未安装 Barcode 条码插件", "请在手机 AutoJs6「插件中心」安装 ML Kit Barcode 插件", it)
                    }
                }
                "yoloDetect" -> {
                    if (isYoloPluginMissing(pluginStatusMap)) {
                        add(Level.WARN, "真机未启用 YOLO NCNN 插件", "请在手机 AutoJs6「插件中心」安装并手动授权启用 YOLO NCNN 插件", it)
                    }
                    if (s("modelDir").isBlank()) {
                        add(Level.ERROR, "YOLO 模型目录为空", "填写包含 model.json / model.ncnn.param / model.ncnn.bin 的目录路径（如 ./models/yolo11n）", it)
                    }
                }
                "flowWhenPresent", "flowRepeatUntil" -> {
                    if (s("value").isBlank() && s("expr").isBlank()) {
                        add(Level.ERROR, "Flow 条件控件定位值为空", "填写目标控件文本/desc/id，或表达式", it)
                    }
                }
            }

            if (b.type in loopTypesWithSleepCheck) {
                val loopBody = b.children["body"].orEmpty()
                if (loopBody.isNotEmpty() && !containsWaitBlock(loopBody)) {
                    add(
                        Level.WARN,
                        "循环体内缺少等待间隔",
                        "连续高速循环容易卡死或被目标应用拦截；建议在循环体末尾加 500ms 安全等待",
                        it,
                        ruleId = "loop_missing_sleep",
                        plainReason = "重复执行动作时如果不喘口气，手机容易发烫卡顿，也容易点太快出错。",
                        quickFix = QuickFix(QuickFixKind.ADD_LOOP_SLEEP, "补上 500ms 间隔", b.id)
                    )
                }
            }

            // N-L9：Kit / $kit / AutoJs6 全局 API 都是运行时保留名，用户不能拿来定义变量/函数
            identifierParams[b.type].orEmpty().forEach { key ->
                warnShadow(s(key).trim(), if (b.type == "funcDef") "函数名" else "变量名", it)
            }

            if (b.type in containerTypes && b.children.values.all { it.isEmpty() }) {
                add(Level.WARN, "容器积木是空的", "容器内没有子积木，执行时会空跑或仅做条件等待", it)
            }
        }

        // 缺 kitBoot 是工程级问题：放在逐块循环里，每个护栏积木都会各报一条，而且每块都要 O(n) 扫一遍 items。
        if (items.none { x -> x.b.type == "kitBoot" }) {
            items.firstOrNull { x -> x.b.type.startsWith("kit") && x.b.type != "kitBoot" }?.let { first ->
                add(
                    Level.ERROR,
                    "缺少「初始化护栏运行时」",
                    "使用护栏积木前，需在脚本开头添加「初始化护栏运行时 (kitBoot)」以创建 \$kit 实例",
                    first,
                    ruleId = "missing_kit_boot",
                    plainReason = "后面用到了护栏积木，但开头还没启动护栏环境，跑起来一定会报错。",
                    quickFix = QuickFix(QuickFixKind.PREPEND_KIT_BOOT, "开头补上护栏初始化")
                )
            }
        }

        val hasKitProject = items.any { it.b.type.startsWith("kit") }
        if (hasKitProject) {
            // 护栏工程内混用原生 swipe / pressBack 会绕过 $kit 的 1.2s 控件缓存失效与挽留弹窗处理
            items.forEach { it ->
                val b = it.b
                val isRawBackKey = b.type == "pressKey" && (b.params["key"]?.asText().orEmpty().ifEmpty { "back" } == "back")
                if (b.type == "swipe" || b.type == "swipeUpList" || b.type == "pressBack" || isRawBackKey) {
                    add(
                        Level.WARN,
                        "护栏脚本混用了原生滑动/返回积木",
                        "原生 swipe()/back() 不会清空 \$kit 的 1.2s 控件树缓存，紧接查找容易读到旧画面；建议替换为护栏版 kitSwipe/kitBack",
                        it,
                        ruleId = "raw_gesture_in_kit",
                        plainReason = "在护栏脚本里用普通滑动/返回可能读到滑屏前的旧界面，升级成护栏版会自动刷新缓存。",
                        quickFix = QuickFix(QuickFixKind.UPGRADE_RAW_GESTURE_TO_KIT, "升级为护栏滑动/返回", b.id)
                    )
                }
            }

            // 检查「点击/等待立即返回」前是否缺失倒计时停留（kitWaitCountdown / sleep >= 5s）
            fun checkMissingCountdown(list: List<Block>, scopeName: String) {
                var hadTaskTap = false
                var hasDwell = false
                list.forEachIndexed { idx, b ->
                    val v = b.params["value"]?.asText().orEmpty()
                    if ((b.type == "kitWaitFor" || b.type == "kitClick") && returnButtonRe.containsMatchIn(v)) {
                        if (hadTaskTap && !hasDwell) {
                            add(
                                Level.WARN,
                                "点击「${v.take(12)}」前缺少倒计时等待",
                                "刚进入浏览落地页直接找「立即返回」会 12s 超时或被判浏览时长不足，建议在前面插入「等倒计时归零 (kitWaitCountdown)」",
                                Item(b, scopeName, idx + 1, emptyList()),
                                ruleId = "missing_countdown_before_return",
                                plainReason = "任务页需要看满倒计时才会出现「立即返回」，缺少倒计时等待会直接超时失败。",
                                quickFix = QuickFix(QuickFixKind.INSERT_KIT_WAIT_COUNTDOWN, "前置插入等倒计时归零", b.id)
                            )
                            // 同一组只报第一块（通常是 kitWaitFor），避免对紧接的 kitClick 重复报两条
                            hasDwell = true
                        }
                    } else if (b.type == "kitWaitCountdown" || (b.type == "sleep" && (b.params["ms"]?.asNumber() ?: 0.0) >= 5000.0)) {
                        hasDwell = true
                    } else if (b.type == "kitClick") {
                        hadTaskTap = true
                        hasDwell = false
                    }
                    b.children.values.forEach { kids -> checkMissingCountdown(kids, scopeName) }
                }
            }
            checkMissingCountdown(project.root.children["body"].orEmpty(), "主程序")
            project.modules.forEach { m -> checkMissingCountdown(m.children["body"].orEmpty(), "模块「${m.name}」") }

            // 检查 kitLaunch 后是否缺少进入活动页步骤而直接找任务按钮
            val mainBodyBlocks = project.root.children["body"].orEmpty()
            val launchIdx = mainBodyBlocks.indexOfFirst { it.type == "kitLaunch" }
            if (launchIdx >= 0) {
                val afterLaunch = mainBodyBlocks.drop(launchIdx + 1)
                val firstAction = afterLaunch.firstOrNull {
                    it.type in setOf("kitOpenDeepLink", "openUrl", "kitWaitFor", "kitClick", "clickNode", "waitText", "kitTaskLoop")
                }
                if (firstAction != null && (firstAction.type == "kitWaitFor" || firstAction.type == "kitClick")) {
                    val v = firstAction.params["value"]?.asText().orEmpty()
                    if (taskButtonEntryRe.containsMatchIn(v)) {
                        add(
                            Level.WARN,
                            "拉起 App 后直接找任务按钮「${v.take(12)}」，可能缺少进入活动页步骤",
                            "\$kit.launch() 只会把 App 切到前台（通常停在首页），建议在前面补一块「深链直达 (kitOpenDeepLink)」或首页入口点击步骤",
                            Item(firstAction, "主程序", mainBodyBlocks.indexOf(firstAction) + 1, emptyList()),
                            ruleId = "kit_launch_without_entry",
                            plainReason = "刚打开 App 通常停在首页，直接找活动页里的任务按钮会一直等不到导致超时。"
                        )
                    }
                }
            }
        }

        if (items.any { it.b.type == "kitBoot" } && items.none { it.b.type == "kitFinish" }) {
            val lastKit = items.lastOrNull { it.b.type.startsWith("kit") }
            add(
                Level.WARN,
                "护栏流程缺少「护栏收尾汇总」",
                "建议在末尾添加「护栏收尾汇总 (kitFinish)」以输出动作统计与 WARN/SUCCESS 判定",
                lastKit,
                ruleId = "missing_kit_finish",
                plainReason = "脚本跑完后没有做收尾汇总，看不到成功/失败统计，也不好判断整体是否成功。",
                quickFix = QuickFix(QuickFixKind.APPEND_KIT_FINISH, "末尾补上收尾汇总")
            )
        }

        // N-L9：kitBoot 必须在第一个其他 kit 积木之前使用
        val mainItems = items.filter { it.scope == "主程序" }
        val kitBootIdx = mainItems.indexOfFirst { it.b.type == "kitBoot" }
        val firstOtherKitIdx = mainItems.indexOfFirst { it.b.type.startsWith("kit") && it.b.type != "kitBoot" }
        if (kitBootIdx >= 0 && firstOtherKitIdx >= 0 && firstOtherKitIdx < kitBootIdx) {
            val offender = mainItems[firstOtherKitIdx]
            add(
                Level.ERROR,
                "护栏积木出现在 kitBoot 之前",
                "kitBoot 必须是第一个护栏积木，否则 \$kit 变量未定义就被使用",
                offender,
                ruleId = "kit_boot_order",
                plainReason = "护栏初始化积木放到了后面，前面的护栏动作找不到它，执行时会报错。",
                quickFix = QuickFix(QuickFixKind.MOVE_KIT_BOOT_FIRST, "把初始化移到最前", offender.b.id)
            )
        }

        val seenClean = mutableMapOf<String, String>() // cleaned -> original name
        project.modules.forEach { m ->
            val name = m.name.trim()
            val cleaned = com.autojs6.studio.catalog.Js.moduleName(name)
            if (name.isEmpty()) add(Level.ERROR, "模块名为空", "模块名用于生成函数名，不能为空")
            else {
                // CodeGen 用 Js.uniqueModuleNames 给后来者自动追加 _2/_3 消歧（函数声明与 moduleCall 共用同一张表），
                // 不会再互相覆盖，这里最多提示一次可辨识性建议，不报阻断性 ERROR。
                val prev = seenClean.put(cleaned, name)
                if (prev != null) add(
                    Level.INFO,
                    "模块名相近：$prev / $name",
                    "两者清洗后都是 $cleaned，生成代码会自动改为 ${cleaned}_2 区分，不影响运行"
                )
            }
            if (m.args.isNotBlank() && !isJsIdentifierList(m.args)) {
                add(Level.ERROR, "模块「$name」参数列表不合法：${m.args}", "参数应为逗号分隔的合法 JS 变量名，例如 title, count")
            } else m.args.split(',').forEach { a -> warnShadow(a.trim(), "模块「$name」参数") }
            if (m.children["body"].isNullOrEmpty()) add(Level.INFO, "模块「$name」是空的", "空模块可以占位，但调用它什么也不做")
        }

        DiagnoseRules681.scan(project, deviceInfo) { issues += it }

        // C2：脚本级 AST 静态线索（与积木级 rawjs_const_reassign 去重）
        issues += ScriptLint.scan(project).filterNot { l ->
            l.ruleId == "lint_const_reassign" &&
                issues.any { it.ruleId == "rawjs_const_reassign" && it.blockId == l.blockId }
        }

        return issues.sortedBy { it.level.ordinal }
    }

    fun fromRun(run: RunResult?): List<Issue> {
        if (run == null) return emptyList()
        val issues = mutableListOf<Issue>()
        if (run.status == "error" && run.error != null) {
            issues += Issue(Level.ERROR, "真机运行抛出异常", run.error, "运行日志")
        }
        if (run.status == "timeout") {
            issues += Issue(Level.ERROR, "真机运行超时被停止", run.error ?: "脚本可能卡在等待或死循环里", "运行日志")
        }
        // 只认运行时自己写出的固定标记（见 RunLogMarkers），用户脚本里 log 的普通文字不算。
        val logs = run.logs
        fun count(vararg markers: String) = logs.count { e -> markers.any { e.msg.contains(it) } }

        count(RunLogMarkers.WAIT_TIMEOUT).let { miss ->
            if (miss > 0) issues += Issue(Level.WARN, "有 $miss 次控件等待超时", "请检查目标控件文本/desc/id 是否变化，或是否需要先进入对应活动页/延长超时", "运行日志")
        }
        count(RunLogMarkers.LOOP_GUARD).let { guard ->
            if (guard > 0) issues += Issue(Level.ERROR, "循环保护触发 $guard 次", "循环条件可能永远为真，或没在成功分支里更新条件", "运行日志")
        }
        // 无障碍异常由 AutoJs6 自己抛错报告：只看 error 级别，「等待无障碍服务就绪」之类的提示不算
        logs.count { it.level == "error" && accessibilityErrorRe.containsMatchIn(it.msg) }.let { acc ->
            if (acc > 0) issues += Issue(Level.ERROR, "无障碍服务异常（$acc 次）", "请到「真机」页检测并重新开启 AutoJs6 无障碍服务", "运行日志")
        }
        count(RunLogMarkers.RISK_HIT).let { risk ->
            if (risk > 0) issues += Issue(Level.WARN, "触发安全验证或风控停手（$risk 次）", "护栏已自动暂停等待人工处理，请勿强行重试", "运行日志")
        }
        count(RunLogMarkers.RISKY_BACK, RunLogMarkers.RISKY_STUCK).let { risky ->
            if (risky > 0) issues += Issue(Level.WARN, "拦截危险落地页并回退（$risky 次）", "请检查点击目标选择器是否过宽误点到商品/结算入口", "运行日志")
        }
        return issues
    }

    private val constDeclRe = Regex("""(?:^|[;{(\s])const\s+([A-Za-z_$][A-Za-z0-9_$]*)\s*=""")
    private val compassStrayGtRe = Regex(">([pk])")

    /** rawJs 调用了真机没装的插件 API 时提示；yolo 是否可用另按 [isYoloPluginMissing] 判断。 */
    private data class PluginCall(val key: String, val re: Regex, val title: String, val hint: String)
    private val rawJsPluginCalls = listOf(
        PluginCall("ocr", Regex("""\bocr\."""), "脚本调用了 ocr，但真机未安装 OCR 插件", "请在手机 AutoJs6 → 插件中心安装 OCR 插件"),
        PluginCall("opencv", Regex("""images\.(findImage|findColor|findMultiColors|matchTemplate)"""), "脚本调用了找图/找色，但真机未安装 OpenCV 插件", "请在手机 AutoJs6 → 插件中心安装 OpenCV 插件"),
        PluginCall("barcode", Regex("""\bbarcode\."""), "脚本调用了条码识别，但真机未安装 Barcode 插件", "请在手机 AutoJs6 → 插件中心安装 ML Kit Barcode 插件"),
        PluginCall("yolo", Regex("""\byolo\.(load|detect)\b"""), "脚本调用了 yolo.load，但真机未启用 YOLO NCNN 插件", "请在手机 AutoJs6 → 插件中心安装并启用 YOLO NCNN 插件")
    )
    private val accessibilityErrorRe = Regex("无障碍服务|AccessibilityService|accessibility", RegexOption.IGNORE_CASE)
    private val loopTypesWithSleepCheck = setOf("forRange", "forOf", "whileGuard")
    private val waitLikeTypes = setOf(
        "sleep", "waitText", "kitWaitFor", "kitWaitCountdown", "flowWhenPresent", "flowRepeatUntil"
    )
    private val returnButtonRe = Regex("立即返回|点击立即返回|已完成.*返回|返回领奖")
    private val taskButtonEntryRe = Regex("\\+\\d+京豆|去完成|去浏览|逛一逛|浏览页面\\d|立即返回|领取奖励|开心收下")

    private fun containsWaitBlock(list: List<Block>): Boolean {
        for (b in list) {
            if (b.type in waitLikeTypes) return true
            if (b.children.values.any { containsWaitBlock(it) }) return true
        }
        return false
    }

    fun summarize(issues: List<Issue>): DiagSummary = DiagSummary(
        total = issues.size,
        errors = issues.count { it.level == Level.ERROR },
        warns = issues.count { it.level == Level.WARN },
        infos = issues.count { it.level == Level.INFO },
        fixable = issues.count { it.canAutoFix }
    )

    /**
     * 对单条支持自动修复的诊断问题应用纯函数修复，返回修复后的新 [Project]；
     * 若不支持修复或已无需修改则返回 null。
     */
    fun applyQuickFix(project: Project, issue: Issue): Project? {
        val fix = issue.quickFix ?: return null
        val targetId = fix.targetBlockId ?: issue.blockId
        val next = when (fix.kind) {
            QuickFixKind.PREPEND_AUTO_WAIT -> {
                val mainBody = project.root.children["body"].orEmpty()
                if (mainBody.firstOrNull()?.type == "autoWait") return null
                // 顶层已有一块但排在 UI 操作之后：挪到最前面（保留原参数），不再叠一块新的
                val existing = mainBody.firstOrNull { it.type == "autoWait" } ?: newBlock("autoWait")
                updateMainBody(project, listOf(existing) + mainBody.filter { it !== existing })
            }
            QuickFixKind.PREPEND_KIT_BOOT -> {
                val mainBody = project.root.children["body"].orEmpty()
                if (mainBody.any { it.type == "kitBoot" }) return null
                updateMainBody(project, listOf(newBlock("kitBoot")) + mainBody)
            }
            QuickFixKind.APPEND_KIT_FINISH -> {
                val mainBody = project.root.children["body"].orEmpty()
                if (mainBody.any { it.type == "kitFinish" }) return null
                updateMainBody(project, mainBody + newBlock("kitFinish"))
            }
            QuickFixKind.MOVE_KIT_BOOT_FIRST -> {
                val mainBody = project.root.children["body"].orEmpty()
                val bootBlock = mainBody.firstOrNull { it.type == "kitBoot" } ?: return null
                val remaining = mainBody.filterNot { it.id == bootBlock.id }
                val firstKitIdx = remaining.indexOfFirst { it.type.startsWith("kit") && it.type != "kitBoot" }
                if (firstKitIdx < 0) return null
                val reordered = remaining.toMutableList().apply { add(firstKitIdx, bootBlock) }
                updateMainBody(project, reordered)
            }
            QuickFixKind.ADD_LOOP_SLEEP -> {
                val id = targetId ?: return null
                updateBlockById(project, id) { b ->
                    val body = b.children["body"].orEmpty()
                    if (containsWaitBlock(body)) b
                    else b.copy(
                        children = b.children + (
                            "body" to (body + newBlock("sleep", mapOf("ms" to ParamValue.Num(500.0))))
                            )
                    )
                }
            }
            QuickFixKind.FIX_SLEEP_ZERO -> {
                val id = targetId ?: return null
                updateBlockById(project, id) { b ->
                    if ((b.params["ms"]?.asNumber() ?: 0.0) > 0.0) b
                    else b.copy(params = b.params + ("ms" to ParamValue.Num(500.0)))
                }
            }
            QuickFixKind.CAP_SLEEP_MAX -> {
                val id = targetId ?: return null
                updateBlockById(project, id) { b ->
                    if ((b.params["ms"]?.asNumber() ?: 0.0) <= 30000.0) b
                    else b.copy(params = b.params + ("ms" to ParamValue.Num(15000.0)))
                }
            }
            QuickFixKind.FIX_WAIT_TIMEOUT -> {
                val id = targetId ?: return null
                updateBlockById(project, id) { b ->
                    if ((b.params["timeout"]?.asNumber() ?: 0.0) > 0.0) b
                    else b.copy(params = b.params + ("timeout" to ParamValue.Num(8000.0)))
                }
            }
            QuickFixKind.FIX_KIT_WAIT_TIMEOUT -> {
                val id = targetId ?: return null
                updateBlockById(project, id) { b ->
                    if ((b.params["timeoutMs"]?.asNumber() ?: 0.0) > 0.0) b
                    else b.copy(params = b.params + ("timeoutMs" to ParamValue.Num(10000.0)))
                }
            }
            QuickFixKind.CAP_WHILE_MAX -> {
                val id = targetId ?: return null
                updateBlockById(project, id) { b ->
                    if ((b.params["max"]?.asNumber() ?: 0.0) <= 50.0) b
                    else b.copy(params = b.params + ("max" to ParamValue.Num(30.0)))
                }
            }
            QuickFixKind.FIX_RAWJS_CONST_REASSIGN -> {
                val id = targetId ?: return null
                val cname = fix.detail.trim()
                if (cname.isEmpty()) return null
                val re = Regex("""(?<![A-Za-z0-9_$])const(\s+${Regex.escape(cname)}\b)""")
                updateBlockById(project, id) { b ->
                    val code = b.params["code"]?.asText().orEmpty()
                    val replaced = re.replace(code, "let$1")
                    if (replaced == code) b
                    else b.copy(params = b.params + ("code" to ParamValue.Text(replaced)))
                }
            }
            QuickFixKind.UPGRADE_RAW_GESTURE_TO_KIT -> {
                val id = targetId ?: return null
                updateBlockById(project, id) { b ->
                    when (b.type) {
                        "swipeUpList" -> b.copy(type = "kitSwipeUp", params = emptyMap())
                        "swipe" -> b.copy(type = "kitSwipe")
                        "pressBack" -> b.copy(
                            type = "kitBack",
                            params = mapOf("dismissLeave" to ParamValue.Bool(true))
                        )
                        "pressKey" -> if (b.params["key"]?.asText().orEmpty().ifEmpty { "back" } == "back") {
                            b.copy(type = "kitBack", params = mapOf("dismissLeave" to ParamValue.Bool(true)))
                        } else b
                        else -> b
                    }
                }
            }
            QuickFixKind.INSERT_KIT_WAIT_COUNTDOWN -> {
                val id = targetId ?: return null
                insertBeforeBlockById(
                    project,
                    id,
                    newBlock(
                        "kitWaitCountdown",
                        mapOf(
                            "minDwellSec" to ParamValue.Num(12.0),
                            "graceSec" to ParamValue.Num(2.0)
                        )
                    )
                )
            }
            QuickFixKind.FIX_INVALID_COMPASS -> {
                val id = targetId ?: return null
                updateBlockById(project, id) { b ->
                    val raw = b.params["compass"]?.asText().orEmpty().trim()
                    if (NodeSelectorEngine.isValidCompass(raw)) return@updateBlockById b
                    val repaired = raw.replace(compassStrayGtRe, "$1")
                    val finalCompass = if (NodeSelectorEngine.isValidCompass(repaired)) repaired else ""
                    b.copy(params = b.params + ("compass" to ParamValue.Text(finalCompass)))
                }
            }
        }
        return if (next == project) null else next
    }

    /**
     * 批量「一键修复全部可自动修复项」纯函数，返回 `(修复后 Project, 实际修复项数)`。
     * 迭代执行直到没有更多可自动修复的告警，天然保证幂等性。
     */
    fun applyAllAutoFixes(project: Project, deviceInfo: DeviceInfo? = null): Pair<Project, Int> {
        var current = project
        var fixedCount = 0
        repeat(24) {
            val issues = scan(current, deviceInfo)
            var nextProject: Project? = null
            for (issue in issues) {
                if (!issue.canAutoFix) continue
                val candidate = applyQuickFix(current, issue)
                if (candidate != null && candidate != current) {
                    nextProject = candidate
                    break
                }
            }
            if (nextProject == null) return current to fixedCount
            current = nextProject
            fixedCount++
        }
        return current to fixedCount
    }

    private fun updateMainBody(project: Project, nextBody: List<Block>): Project =
        project.copy(root = project.root.copy(children = project.root.children + ("body" to nextBody)))

    private fun updateBlockById(project: Project, id: String, transform: (Block) -> Block): Project {
        val rootBody = project.root.children["body"].orEmpty()
        val nextRootBody = TreeOps.replace(rootBody, id, transform)
        val nextModules = project.modules.map { m ->
            val mBody = m.children["body"].orEmpty()
            val updated = TreeOps.replace(mBody, id, transform)
            if (updated == mBody) m else m.copy(children = m.children + ("body" to updated))
        }
        return project.copy(
            root = project.root.copy(children = project.root.children + ("body" to nextRootBody)),
            modules = nextModules
        )
    }

    private fun insertBeforeBlockById(project: Project, targetId: String, toInsert: Block): Project {
        fun insertInList(list: List<Block>): Pair<List<Block>, Boolean> {
            val out = mutableListOf<Block>()
            var inserted = false
            for (b in list) {
                if (!inserted && b.id == targetId) {
                    out += toInsert
                    out += b
                    inserted = true
                } else {
                    var childChanged = false
                    val nextChildren = b.children.mapValues { (_, kids) ->
                        if (inserted) kids else {
                            val (nextKids, hit) = insertInList(kids)
                            if (hit) {
                                inserted = true
                                childChanged = true
                            }
                            nextKids
                        }
                    }
                    out += if (childChanged) b.copy(children = nextChildren) else b
                }
            }
            return out to inserted
        }
        val rootBody = project.root.children["body"].orEmpty()
        val (nextRoot, hitRoot) = insertInList(rootBody)
        if (hitRoot) {
            return project.copy(root = project.root.copy(children = project.root.children + ("body" to nextRoot)))
        }
        val nextModules = project.modules.map { m ->
            val mBody = m.children["body"].orEmpty()
            val (nextBody, hit) = insertInList(mBody)
            if (hit) m.copy(children = m.children + ("body" to nextBody)) else m
        }
        return project.copy(modules = nextModules)
    }

    /** Human-readable block label used in diagnostics and the audit panel. */
    private val jsIdentifier = Regex("^[A-Za-z_$][A-Za-z0-9_$]*$")
    private val jsReserved = setOf(
        "break", "case", "catch", "class", "const", "continue", "debugger", "default", "delete", "do",
        "else", "export", "extends", "finally", "for", "function", "if", "import", "in", "instanceof",
        "new", "return", "super", "switch", "this", "throw", "try", "typeof", "var", "void", "while",
        "with", "yield", "let", "static", "enum", "await", "null", "true", "false"
    )

    /** ASCII-only on purpose: Rhino's ES6 mode rejects some Unicode identifiers other engines accept. */
    fun isJsIdentifier(text: String): Boolean = jsIdentifier.matches(text) && text !in jsReserved

    fun isJsReserved(text: String): Boolean = text in jsReserved

    /** Blank, or every comma-separated item is a valid identifier (`a, b`). */
    fun isJsIdentifierList(text: String): Boolean =
        text.isBlank() || text.split(',').all { isJsIdentifier(it.trim()) }

    fun blockLabel(block: Block): String {
        val def = Catalog.byType(block.type) ?: return block.type
        return Catalog.cleanName(def)
    }

    /**
     * 判断 YOLO 插件是否缺失：
     *  - 若真机回报了 6.8+ 插件列表但未找到可用的 yolo 条目（或明确为 available = false），即提示缺失。
     */
    private fun isYoloPluginMissing(pluginStatusMap: Map<String, com.autojs6.studio.bridge.DevicePluginStatus>): Boolean {
        if (pluginStatusMap.isEmpty()) return false
        val matched = pluginStatusMap.values.filter { st ->
            st.id.equals("yolo", ignoreCase = true) ||
                st.id.startsWith("yolo", ignoreCase = true) ||
                st.activePlugins.any { it.contains("yolo", ignoreCase = true) }
        }
        return matched.isEmpty() || matched.none { it.available }
    }

    /** 剥离 JS 的注释、字符串和正则字面量，实现见 [JsSourceMask]。 */
    internal fun stripJsCommentsAndStrings(code: String): String = JsSourceMask.strip(code)
}
