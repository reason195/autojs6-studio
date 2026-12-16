package com.autojs6.studio.ui.code

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

/** 语法高亮配色，浅/暗两套。 */
data class SyntaxColors(
    val keyword: Color, val string: Color, val comment: Color,
    val number: Color, val api: Color, val plain: Color
) {
    companion object {
        val Light = SyntaxColors(Color(0xFF7C3AED), Color(0xFF15803D), Color(0xFF94A3B8), Color(0xFFC2410C), Color(0xFF2563EB), Color(0xFF0F172A))
        val Dark = SyntaxColors(Color(0xFFC792EA), Color(0xFF7EE787), Color(0xFF6E7681), Color(0xFFFFA657), Color(0xFF79C0FF), Color(0xFFE6EDF3))
    }
}

/**
 * 零依赖的轻量 JS 单行词法高亮：关键字、字符串/模板字面量、注释、数字/布尔、AutoJs6 常用 API。
 * 按行处理（CodePane 本身按行渲染），跨行块注释用 [inBlockComment] 状态衔接。
 */
object JsSyntaxHighlighter {
    private val KEYWORDS = setOf(
        "var", "let", "const", "function", "return", "if", "else", "for", "while", "do", "break",
        "continue", "switch", "case", "default", "try", "catch", "finally", "throw", "new", "typeof",
        "instanceof", "in", "of", "this", "delete", "void", "null", "undefined", "true", "false"
    )
    private val API = setOf(
        "auto", "text", "desc", "id", "className", "click", "longClick", "sleep", "toast", "log",
        "console", "launch", "launchApp", "app", "swipe", "press", "back", "home", "images",
        "captureScreen", "requestScreenCapture", "device", "files", "threads", "events", "ui",
        "selector", "textContains", "descContains", "idContains", "textMatch", "descMatch",
        "idMatch", "classNameMatch", "waitFor", "exists", "findOne", "findOnce", "pickup", "detect",
        "smartClick", "clickIfExists", "clickAny", "findAny", "scrollUntil", "typeInto",
        "dismissPopups", "waitForStable", "waitForGone", "waitForVisible", "launchAndWait",
        "backUntil", "backToApp", "toggle", "select", "flow", "ocr", "barcode", "pangu",
        "opencc", "ai", "aj6_kit", "setClip", "getClip", "http", "shell", "exit"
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
