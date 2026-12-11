package com.autojs6.studio.diagnose

/**
 * AutoJs6（Rhino）注入到脚本全局作用域的名字。
 *
 * 用户把变量或函数取成这些名字时，会遮蔽内置 API：例如 `let text = "标题"` 之后，
 * 积木生成的 `text("确定").findOne()` 调到的其实是字符串，运行时报「text is not a function」。
 * 这类问题体检不报错、生成阶段也不报错，只有推到真机才暴露，所以必须在诊断阶段就拦下。
 *
 * 名单来源：AutoJs6 文档的全局函数与命名空间，以及 `runtime/KitPrimSource.kt` 的 PRIM 封装层
 * 实际用到的名字（两者取并集，宁可多报不可漏报）。
 */
object AutoJs6Globals {

    /** 选择器与控件查询：返回 UiSelector，用户同名变量会让 `text("…")` 变成「调用字符串」。 */
    private val selectors = setOf(
        "text", "textContains", "textStartsWith", "textEndsWith", "textMatches",
        "desc", "descContains", "descStartsWith", "descEndsWith", "descMatches",
        "id", "idContains", "idStartsWith", "idEndsWith", "idMatches",
        "className", "classNameContains", "classNameMatches",
        "packageName", "packageNameContains", "packageNameMatches",
        "bounds", "boundsInside", "boundsContains", "boundsOverlaps",
        "clickable", "checkable", "checked", "selected", "enabled", "focusable",
        "focused", "scrollable", "longClickable", "visibleToUser", "editable",
        "drawingOrder", "depth", "row", "rowSpan", "column", "columnSpan",
        "selector", "UiSelector", "UiObject", "UiObjectCollection"
    )

    /** 动作与系统：click / swipe / back / home …… 同名变量会让 `click(x, y)` 失效。 */
    private val actions = setOf(
        "click", "longClick", "clickable", "swipe", "scroll", "scrollUp", "scrollDown",
        "scrollForward", "scrollBackward", "back", "home", "recents", "notifications",
        "quickSettings", "powerDialog", "splitScreen", "lockScreen",
        "press", "input", "setText", "paste", "copy", "cut", "selectAll",
        "sleep", "waitForActivity", "waitForPackage",
        "toast", "toastLog", "log", "print", "err", "console",
        "openConsole", "clearConsole", "showConsole", "hideConsole"
    )

    /** 环境与应用：currentPackage / currentActivity / launch / launchApp / app / device。 */
    private val environment = setOf(
        "currentPackage", "currentActivity",
        "launch", "launchApp", "launchPackage", "getPackageName", "getAppName",
        "openAppSetting", "viewFile", "editFile", "uninstall",
        "app", "device", "context", "activity", "runtime",
        "shell", "su", "RootShell", "root",
        "random", "requiresApi", "requiresAutojsVersion",
        "importClass", "importPackage", "Packages", "java", "javax", "javafx", "org", "com", "edu", "net",
        "JavaAdapter", "JavaImporter", "runtime", "exit", "isStopped", "isRunning",
        "setScreenMetrics", "requestScreenCapture", "stopScreenCapture"
    )

    /** 命名空间对象：images / files / http / threads / timers / ui / dialogs …… */
    private val namespaces = setOf(
        "images", "colors", "ocr", "mlkit", "paddle", "gmlkit", "yolo",
        "files", "storages", "sharedPreferences",
        "http", "okhttp", "web", "webview",
        "threads", "timers", "events", "sensors", "recorder",
        "ui", "floaty", "dialogs", "build", "widget",
        "media", "plugins", "automator", "accessibility",
        "keys", "KeyEvent", "KeyCode",
        "intent", "Intent", "Uri", "settings", "System",
        "base64", "crypto", "zip", "zips", "digest", "encryption",
        "s13n", "continuation", "coroutine",
        "rhino", "engines", "execution",
        "work", "tasks", "schedule",
        "e4x", "xml", "json", "JSON",
        "global", "globalThis", "this", "arguments",
        "Math", "Date", "String", "Number", "Boolean", "Array", "Object",
        "RegExp", "Error", "TypeError", "ReferenceError", "SyntaxError", "RangeError",
        "parseInt", "parseFloat", "isNaN", "isFinite",
        "encodeURI", "decodeURI", "encodeURIComponent", "decodeURIComponent",
        "eval", "Function", "NaN", "Infinity", "undefined", "null"
    )

    /** 全部保留名（用户变量 / 函数 / 模块参数不允许使用）。 */
    val all: Set<String> = selectors + actions + environment + namespaces

    /**
     * 只拦截「会真的让生成代码跑不起来」的名字。
     *
     * 像 `enabled` / `checked` / `row` 这类也是 UiSelector 的链式方法名，但它们是**方法**不是全局函数，
     * 用户声明 `let enabled = true` 不会影响 `selector.enabled(true)`，所以不放进 all 里全局拦截。
     * 这里挑出的子集是「声明同名顶层变量就一定会破坏生成代码」的那部分。
     */
    val dangerousShadows: Set<String> = setOf(
        // 生成器最常用的选择器与动作（GenContext.selector / Catalog 各积木）
        "text", "textContains", "textMatches", "desc", "descContains", "descMatches",
        "id", "idMatches", "className", "classNameMatches", "packageName",
        "click", "longClick", "swipe", "scroll", "back", "home", "recents",
        "press", "input", "setText", "sleep", "toast", "log", "print",
        "currentPackage", "currentActivity", "launch", "launchApp",
        "waitForActivity", "waitForPackage", "requestScreenCapture", "setScreenMetrics",
        // 命名空间：遮蔽后整个 API 面都没了
        "images", "ocr", "files", "http", "threads", "timers", "ui", "dialogs",
        "floaty", "events", "sensors", "media", "app", "device", "automator",
        "console", "engines", "storages", "colors", "base64", "shell",
        // Rhino / JS 内建：遮蔽后 PRIM 的 root()/eval 也会拿到用户的值
        "global", "globalThis", "eval", "Math", "Date", "JSON"
    )

    /** 护栏运行时自身的保留名（kitBoot 创建）。 */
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

