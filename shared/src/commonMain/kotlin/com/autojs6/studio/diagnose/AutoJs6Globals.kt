package com.autojs6.studio.diagnose

/**
 * AutoJs6 `6.8.1`（Rhino）注入到脚本全局作用域的名字。
 *
 * 核对来源：GitHub `SuperMonster003/AutoJs6` v6.8.1（build 7732）的
 * `@ScriptModule` 注册表、`SelectorModule`、`FlowModule`、`ToolkitApi` 与 `GlobalModule`。
 *
 * 用户把变量或函数取成这些名字时，会遮蔽内置 API：例如 `let text = "标题"` 之后，
 * 积木生成的 `text("确定").findOne()` 调到的其实是字符串，运行时报「text is not a function」。
 */
object AutoJs6Globals {

    /** 选择器与控件查询（含 AutoJs6 6.8.1 新增的 `select` / `*Match` / `pickup` / `detect` / `existsAll` / `existsOne`）。 */
    private val selectors = setOf(
        "text", "textContains", "textStartsWith", "textEndsWith", "textMatches", "textMatch",
        "desc", "descContains", "descStartsWith", "descEndsWith", "descMatches", "descMatch",
        "id", "idContains", "idStartsWith", "idEndsWith", "idMatches", "idMatch",
        "className", "classNameContains", "classNameStartsWith", "classNameEndsWith", "classNameMatches", "classNameMatch",
        "packageName", "packageNameContains", "packageNameStartsWith", "packageNameEndsWith", "packageNameMatches", "packageNameMatch",
        "content", "contentContains", "contentStartsWith", "contentEndsWith", "contentMatches", "contentMatch",
        "bounds", "boundsInside", "boundsContains", "boundsOverlaps",
        "clickable", "checkable", "checked", "selected", "enabled", "focusable",
        "focused", "scrollable", "longClickable", "visibleToUser", "editable",
        "drawingOrder", "depth", "row", "rowSpan", "column", "columnSpan",
        "selector", "select", "pickup", "detect", "existsAll", "existsOne",
        "UiSelector", "UiObject", "UiObjectCollection"
    )

    /** 动作、系统与 AutoJs6 6.8.1 原生 Toolkit / Flow 全局入口。 */
    private val actions = setOf(
        "click", "longClick", "swipe", "scroll", "scrollUp", "scrollDown",
        "scrollForward", "scrollBackward", "back", "home", "recents", "notifications",
        "quickSettings", "powerDialog", "splitScreen", "lockScreen",
        "press", "input", "setText", "paste", "copy", "cut", "selectAll",
        "sleep", "wait", "waitForActivity", "waitForPackage",
        "waitAsync", "waitThenClick", "clickWait", "waitThenClickBounds", "clickBoundsWait",
        "waitForStable", "waitForStableThenClick", "clickWhenStable",
        "waitForStableThenClickBounds", "clickBoundsWhenStable",
        "clickWhenStableAfter", "clickBoundsWhenStableAfter",
        "waitForVisible", "waitForHidden", "waitForGone",
        "smartClick", "smartClickBounds", "clickIfExists", "clickBoundsIfExists",
        "clickAny", "clickBoundsAny", "findAny", "scrollUntil", "typeInto",
        "dismissPopups", "collectList", "launchAndWait", "backUntil", "backToApp",
        "toast", "toastLog", "log", "print", "err", "console",
        "openConsole", "clearConsole", "showConsole", "hideConsole",
        "getClip", "setClip"
    )

    /** 环境、应用与图像全局函数（`ImagesModule` 暴露的 9 个全局函数等）。 */
    private val environment = setOf(
        "currentPackage", "currentActivity", "currentComponent",
        "launch", "launchApp", "launchPackage", "getPackageName", "getAppName",
        "openAppSetting", "viewFile", "editFile", "uninstall",
        "app", "device", "context", "activity", "runtime",
        "shell", "su", "RootShell", "RootAutomator", "root",
        "random", "requiresApi", "requiresAutojsVersion",
        "importClass", "importPackage", "Packages", "java", "javax", "javafx", "org", "com", "edu", "net",
        "JavaAdapter", "JavaImporter", "exit", "isStopped", "isRunning",
        "setScreenMetrics", "captureScreen", "requestScreenCapture", "requestScreenCaptureAsync", "stopScreenCapture",
        "findColor", "findColorInRegion", "findColorEquals", "findMultiColors", "findImage", "findImageInRegion",
        "WIDTH", "HEIGHT", "cX", "cY", "cYx", "cXy"
    )

    /** 全部 AutoJs6 6.8.1 `@ScriptModule` 命名空间与 JS 内建对象。 */
    private val namespaces = setOf(
        // AutoJs6 6.8.1 核心与扩展模块（68 个 @ScriptModule 同步）
        "ai", "alarms", "audio", "auto", "autojs", "automator",
        "barcode", "base64", "canvas", "Canvas", "Color", "colors", "compose",
        "continuation", "coroutine", "crypto", "cvt", "debugging",
        "dialogs", "engines", "epub", "events", "execution",
        "files", "floaty", "flow", "fmt", "http", "images", "imgui",
        "isNullish", "jsox", "keys", "KeyEvent", "KeyCode",
        "mail", "media", "mediainfo", "memory", "mime",
        "nanoid", "notice", "ocr", "mlkit", "paddle", "gmlkit", "yolo",
        "opencc", "pangu", "pdf", "pinyin", "pinyin4j", "plugins",
        "powerManager", "power_manager", "qrcode", "recorder",
        "rhino", "s13n", "sensors", "settings", "shizuku", "species",
        "speech", "sqlite", "storages", "sharedPreferences", "sysprops",
        "tasks", "threads", "timers", "tts", "ui", "util", "video",
        "web", "webview", "WebSocket", "widget", "work", "workManager", "work_manager",
        "xlsx", "zip", "zips", "digest", "encryption", "okhttp", "build",
        "intent", "Intent", "Uri", "System", "Arrayx", "Mathx", "Numberx",
        "e4x", "xml", "json", "JSON", "Promise", "ResultAdapter",
        "global", "globalThis", "this", "arguments",
        "Math", "Date", "String", "Number", "Boolean", "Array", "Object",
        "RegExp", "Error", "TypeError", "ReferenceError", "SyntaxError", "RangeError",
        "parseInt", "parseFloat", "isNaN", "isFinite",
        "encodeURI", "decodeURI", "encodeURIComponent", "decodeURIComponent",
        "eval", "Function", "NaN", "Infinity", "undefined", "null"
    )

    /** 全部保留名（供静态分析与自动补全参考）。 */
    val all: Set<String> = selectors + actions + environment + namespaces

    /**
     * 只拦截「声明同名顶层变量就一定会破坏生成代码或 AutoJs6 6.8.1 核心 API」的子集。
     *
     * `enabled` / `checked` / `row` / `count` 等仅作为链式方法或常见业务变量名，不放进此集合。
     */
    val dangerousShadows: Set<String> = setOf(
        // 选择器与 6.8.1 新增选择入口
        "text", "textContains", "textMatches", "textMatch",
        "desc", "descContains", "descMatches", "descMatch",
        "id", "idMatches", "idMatch",
        "className", "classNameMatches", "classNameMatch",
        "packageName", "selector", "select", "pickup", "detect", "existsAll", "existsOne",
        // 动作、6.8.1 Toolkit & Flow 全局入口
        "click", "longClick", "swipe", "scroll", "back", "home", "recents",
        "press", "input", "setText", "sleep", "toast", "log", "print",
        "smartClick", "clickIfExists", "clickAny", "findAny", "scrollUntil",
        "typeInto", "dismissPopups", "collectList", "launchAndWait", "backUntil", "backToApp",
        "waitAsync", "waitThenClick", "waitForStable", "waitForVisible", "waitForHidden", "waitForGone",
        "currentPackage", "currentActivity", "launch", "launchApp", "launchPackage",
        "waitForActivity", "waitForPackage", "captureScreen", "requestScreenCapture", "setScreenMetrics",
        // 核心命名空间（含 6.8.1 新增模块）
        "auto", "autojs", "automator", "flow", "ai",
        "images", "ocr", "barcode", "qrcode", "yolo", "pangu", "opencc", "pinyin", "pinyin4j",
        "files", "http", "web", "threads", "timers", "tasks", "ui", "dialogs",
        "floaty", "events", "sensors", "media", "mediainfo", "app", "device",
        "console", "engines", "storages", "sqlite", "colors", "base64", "crypto", "zip",
        "shell", "shizuku", "tts", "speech", "pdf", "xlsx", "epub", "mail", "plugins",
        // Rhino / JS 内建
        "global", "globalThis", "eval", "Math", "Date", "JSON", "Promise"
    )

    /** 护栏运行时自身的保留名（兼容旧工程 kitBoot）。 */
    private val kitNames = setOf("Kit", "\$kit")

    /** 返回该名字的保留原因文案；不是保留名时返回 null。供 Diagnose 的 N-L9 规则统一判断。 */
    fun reservedKind(ident: String): String? = when (ident) {
        in kitNames -> "是护栏运行时保留名"
        in dangerousShadows -> "与 AutoJs6 内置 API 同名"
        else -> null
    }

    /** Kit / \$kit 会让整段脚本不执行，是 ERROR；其余内置名只是遮蔽，是 WARN。 */
    fun levelFor(ident: String): Level = if (ident in kitNames) Level.ERROR else Level.WARN

    /** 给出修复建议：护栏名指向 kitBoot；AutoJs6 全局名建议加 my 前缀。 */
    fun hintFor(ident: String): String = when (ident) {
        in kitNames -> "Kit 和 \$kit 由 kitBoot 创建，请使用其他名称"
        else -> "声明后 $ident(…) 会调到你定义的变量上，报「$ident is not a function」。" +
            "请换个名字，例如 my${ident.replaceFirstChar { c -> c.uppercaseChar() }}"
    }
}
