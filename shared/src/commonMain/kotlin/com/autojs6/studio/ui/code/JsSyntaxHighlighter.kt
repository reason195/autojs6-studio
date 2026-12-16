package com.autojs6.studio.ui.code

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

/** 语法高亮配色，浅/暗两套（参考 AutoJs6 编辑器 light_plus / dark_plus 主题）。 */
data class SyntaxColors(
    val keyword: Color, val string: Color, val comment: Color,
    val number: Color, val api: Color, val plain: Color,
    val regexp: Color = Color(0xFF811F3F)
) {
    companion object {
        val Light = SyntaxColors(Color(0xFF7C3AED), Color(0xFF15803D), Color(0xFF64748B), Color(0xFFC2410C), Color(0xFF2563EB), Color(0xFF0F172A), Color(0xFF811F3F))
        val Dark = SyntaxColors(Color(0xFFC792EA), Color(0xFF7EE787), Color(0xFF6A9955), Color(0xFFFFA657), Color(0xFF79C0FF), Color(0xFFE6EDF3), Color(0xFFD16969))
    }
}

/**
 * 零依赖的轻量 JS 单行词法高亮：关键字、字符串/模板字面量、注释、数字/布尔、AutoJs6 常用 API。
 * 按行处理（CodePane 本身按行渲染），跨行块注释用 [inBlockComment] 状态衔接。
 */
object JsSyntaxHighlighter {
    private val REGEX_PRECEDING_KEYWORDS = setOf(
        "return", "throw", "case", "in", "of", "typeof", "void", "delete", "new", "else", "do", "await", "yield"
    )
    private val KEYWORDS = setOf(
        "var", "let", "const", "function", "return", "if", "else", "for", "while", "do", "break",
        "continue", "switch", "case", "default", "try", "catch", "finally", "throw", "new", "typeof",
        "instanceof", "in", "of", "this", "delete", "void", "null", "undefined", "true", "false"
    )
    private val API = setOf(
        "auto", "autojs", "automator", "text", "desc", "id", "className", "packageName", "content",
        "click", "longClick", "sleep", "toast", "toastLog", "log", "print", "console", "launch",
        "launchApp", "launchPackage", "app", "swipe", "press", "back", "home", "recents", "images",
        "captureScreen", "requestScreenCapture", "device", "files", "threads", "events", "ui",
        "selector", "select", "textContains", "descContains", "idContains", "contentContains",
        "classNameContains", "textMatch", "descMatch", "idMatch", "contentMatch", "classNameMatch",
        "textMatches", "descMatches", "idMatches", "contentMatches", "waitFor", "exists", "findOne",
        "findOnce", "untilFind", "pickup", "detect", "smartClick", "clickIfExists", "clickAny",
        "findAny", "scrollUntil", "typeInto", "dismissPopups", "waitForStable", "waitForGone",
        "waitForVisible", "launchAndWait", "backUntil", "backToApp", "toggle", "flow", "ocr",
        "barcode", "qrcode", "yolo", "pangu", "opencc", "pinyin", "pinyin4j", "ai", "shizuku",
        "notice", "alarms", "tts", "speech", "pdf", "xlsx", "epub", "mail", "sqlite", "crypto",
        "mime", "nanoid", "jsox", "fmt", "compose", "imgui", "mediainfo", "dialogs", "floaty",
        "sensors", "storages", "timers", "tasks", "colors", "base64", "zip", "web", "webview",
        "util", "engines", "media", "setClip", "getClip", "http", "shell", "exit",
        "currentPackage", "currentActivity", "waitForActivity", "waitForPackage",
        "setScreenMetrics", "cX", "cY", "cYx", "cXy", "isNullish"
    )

    fun highlight(line: String, c: SyntaxColors, startInBlockComment: Boolean = false): Pair<AnnotatedString, Boolean> {
        var inBlock = startInBlockComment
        val out = buildAnnotatedString {
            var i = 0
            val n = line.length
            fun span(color: Color, s: String, italic: Boolean = false, bold: Boolean = false) =
                withStyle(SpanStyle(color = color, fontStyle = if (italic) FontStyle.Italic else null, fontWeight = if (bold) FontWeight.SemiBold else null)) { append(s) }
            while (i < n) {
                if (inBlock) {
                    val end = line.indexOf("*/", i)
                    val stop = if (end < 0) n else end + 2
                    span(c.comment, line.substring(i, stop), italic = true)
                    if (end >= 0) inBlock = false
                    i = stop
                    continue
                }
                val ch = line[i]
                when {
                    line.startsWith("//", i) -> { span(c.comment, line.substring(i), italic = true); i = n }
                    line.startsWith("/*", i) -> { inBlock = true }
                    ch == '/' -> {
                        var p = i - 1
                        while (p >= 0 && line[p].isWhitespace()) p--
                        val canStartRegex = when {
                            p < 0 -> true
                            line[p] == '+' || line[p] == '-' -> !(p > 0 && line[p - 1] == line[p])
                            line[p] in "=([,;:!&|?*~^%{}" -> true
                            line[p].isLetterOrDigit() || line[p] == '_' || line[p] == '$' -> {
                                var ws = p
                                while (ws > 0 && (line[ws - 1].isLetterOrDigit() || line[ws - 1] == '_' || line[ws - 1] == '$')) ws--
                                val notMember = ws == 0 || line[ws - 1] != '.'
                                notMember && line.substring(ws, p + 1) in REGEX_PRECEDING_KEYWORDS
                            }
                            else -> false
                        }
                        var j = if (canStartRegex) i + 1 else n
                        var inClass = false
                        while (j < n) {
                            val cj = line[j]
                            if (cj == '\\') { j += 2; continue }
                            if (cj == '[') inClass = true
                            else if (cj == ']' && inClass) inClass = false
                            else if (cj == '/' && !inClass) break
                            j++
                        }
                        if (canStartRegex && j < n && j > i + 1 && line[j] == '/') {
                            var k = j + 1
                            while (k < n && line[k] in "gimsuydv") k++
                            span(c.regexp, line.substring(i, k))
                            i = k
                        } else {
                            span(c.plain, "/"); i++
                        }
                    }
                    ch == '"' || ch == '\'' || ch == '`' -> {
                        var j = i + 1
                        while (j < n && line[j] != ch) { if (line[j] == '\\') j++; j++ }
                        val stop = minOf(n, j + 1)
                        span(c.string, line.substring(i, stop)); i = stop
                    }
                    ch.isDigit() -> {
                        var j = i
                        while (j < n && (line[j].isLetterOrDigit() || line[j] == '.')) j++
                        span(c.number, line.substring(i, j)); i = j
                    }
                    ch.isLetter() || ch == '_' || ch == '$' -> {
                        var j = i
                        while (j < n && (line[j].isLetterOrDigit() || line[j] == '_' || line[j] == '$')) j++
                        val w = line.substring(i, j)
                        val prevDot = i > 0 && line[i - 1] == '.'
                        when {
                            w == "true" || w == "false" -> span(c.number, w)
                            w in KEYWORDS -> span(c.keyword, w, bold = true)
                            w in API && !prevDot -> span(c.api, w)
                            else -> span(c.plain, w)
                        }
                        i = j
                    }
                    else -> { span(c.plain, ch.toString()); i++ }
                }
            }
        }
        return out to inBlock
    }

    /** 整段代码按行高亮，正确衔接跨行块注释。 */
    fun highlightLines(lines: List<String>, c: SyntaxColors): List<AnnotatedString> {
        var block = false
        return lines.map { l -> val (s, b) = highlight(l, c, block); block = b; s }
    }
}
