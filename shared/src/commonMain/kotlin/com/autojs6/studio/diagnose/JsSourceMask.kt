package com.autojs6.studio.diagnose

/**
 * 把 JS 源码里的注释、字符串、正则字面量替换成空白（保留换行），只留下代码骨架，供文本匹配使用。
 *
 * 只用于诊断里的文本匹配（rawJs 的 const 重赋值检查），不参与生成或执行，所以误判的代价
 * 只是多一条或少一条提示。旧实现不认正则字面量：`const r = /"x"/; const c = 1` 里正则中的引号
 * 被当成字符串起点，之后的引号全部错位，带正则的脚本可能整段被当成字符串吞掉，检查就此失效。
 *
 * `/` 是除号还是正则起点，看前一个有效字符：前面是右括号、右方括号、标识符、数字时是除号，
 * 否则是正则。`a / b / c` 因此仍按两次除法处理。`return /x/` 这类关键字后紧跟正则的情况，
 * 靠回读前一个单词是否为关键字来识别。
 *
 * 不处理的地方：反引号里的 `${…}` 不单独解析，模板字面量里的代码不参与检查。
 */
internal object JsSourceMask {

    /** 这些关键字之后只能是表达式，所以 `/` 是正则起点。 */
    private val regexKeywords = setOf(
        "return", "typeof", "instanceof", "in", "of", "new", "delete", "void",
        "throw", "case", "do", "else", "yield", "await"
    )

    fun strip(code: String): String {
        val sb = StringBuilder(code.length)
        var i = 0
        var prev = ' ' // 上一个原样输出的非空白字符，决定 `/` 的含义
        val n = code.length
        while (i < n) {
            val ch = code[i]
            val next = if (i + 1 < n) code[i + 1] else ' '
            when {
                ch == '/' && next == '/' -> {
                    i += 2
                    while (i < n && code[i] != '\n') i++
                }
                ch == '/' && next == '*' -> {
                    i += 2
                    while (i + 1 < n && !(code[i] == '*' && code[i + 1] == '/')) {
                        if (code[i] == '\n') sb.append('\n')
                        i++
                    }
                    i = (i + 2).coerceAtMost(n)
                }
                ch == '/' && !isRegexStart(code, i, prev) -> {
                    sb.append('/')
                    i++
                }
                ch == '/' -> {
                    // 正则字面量：读到未转义的 `/` 为止，字符类 [...] 里的 `/` 不算结束
                    sb.append(' ')
                    i++
                    var inClass = false
                    while (i < n && (inClass || code[i] != '/')) {
                        val c = code[i]
                        if (c == '\\' && i + 1 < n) i++
                        else if (c == '\n') break // 未闭合的正则停在本行
                        else if (c == '[') inClass = true
                        else if (c == ']') inClass = false
                        i++
                    }
                    if (i < n && code[i] == '/') i++
                    while (i < n && code[i].isLetter()) i++ // 标志位 g / i / m …
                    prev = ')' // 正则之后的 `/` 是除号
                }
                ch == '"' || ch == '\'' || ch == '`' -> {
                    val q = ch
                    sb.append(' ')
                    i++
                    while (i < n && code[i] != q) {
                        if (code[i] == '\\' && i + 1 < n) {
                            i += 2
                        } else {
                            if (code[i] == '\n') {
                                // 普通字符串不能跨行：未闭合时停在本行，换行留给外层原样输出，否则会多出一个换行
                                if (q != '`') break
                                sb.append('\n')
                            }
                            i++
                        }
                    }
                    if (i < n && code[i] == q) i++
                    prev = q // 字符串之后的 `/` 是除号，例如 `"a" / 2`
                }
                else -> {
                    sb.append(ch)
                    if (!ch.isWhitespace()) prev = ch
                    i++
                }
            }
        }
        return sb.toString()
    }

    /**
     * 与 [strip] 相同的词法规则，但输出与输入**等长**：被替换的注释、字符串、正则都变成
     * 等长空格（保留换行）。方便调用方按同一套下标去切分原始源码（例如按顶层 `;` 分句），
     * 注释或正则里的分号不会再把语句切断。
     */
    fun maskPreservingLength(code: String): String {
        val sb = StringBuilder(code.length)
        var i = 0
        var prev = ' '
        val n = code.length
        fun blanks(from: Int, to: Int) {
            for (k in from until to) sb.append(if (code[k] == '\n') '\n' else ' ')
        }
        while (i < n) {
            val ch = code[i]
            val next = if (i + 1 < n) code[i + 1] else ' '
            when {
                ch == '/' && next == '/' -> {
                    val start = i
                    i += 2
                    while (i < n && code[i] != '\n') i++
                    blanks(start, i)
                }
                ch == '/' && next == '*' -> {
                    val start = i
                    i += 2
                    while (i + 1 < n && !(code[i] == '*' && code[i + 1] == '/')) i++
                    i = (i + 2).coerceAtMost(n)
                    blanks(start, i)
                }
                ch == '/' && !isRegexStart(code, i, prev) -> {
                    sb.append('/')
                    i++
                }
                ch == '/' -> {
                    val start = i
                    i++
                    var inClass = false
                    while (i < n && (inClass || code[i] != '/')) {
                        val c = code[i]
                        if (c == '\\' && i + 1 < n) i++
                        else if (c == '\n') break
                        else if (c == '[') inClass = true
                        else if (c == ']') inClass = false
                        i++
                    }
                    if (i < n && code[i] == '/') i++
                    while (i < n && code[i].isLetter()) i++
                    blanks(start, i)
                    prev = ')'
                }
                ch == '"' || ch == '\'' || ch == '`' -> {
                    val q = ch
                    val start = i
                    i++
                    while (i < n && code[i] != q) {
                        if (code[i] == '\\' && i + 1 < n) {
                            i += 2
                        } else {
                            if (code[i] == '\n' && q != '`') break
                            i++
                        }
                    }
                    if (i < n && code[i] == q) i++
                    blanks(start, i)
                    prev = q
                }
                else -> {
                    sb.append(ch)
                    if (!ch.isWhitespace()) prev = ch
                    i++
                }
            }
        }
        return sb.toString()
    }

    /** [index] 处的 `/` 是否为正则起点。 */
    private fun isRegexStart(code: String, index: Int, prev: Char): Boolean {
        if (prev.isLetterOrDigit() || prev == '_' || prev == '$') {
            // 前面是标识符或数字：只有 `return` / `typeof` 这类关键字后面才可能是正则
            return prev.isLetter() && wordBefore(code, index) in regexKeywords
        }
        if (prev != '+' && prev != '-') return prev !in ")]\"'`"
        // `a++ / 2` 是除法，`a + /re/` 是正则：看这个 `+` 前面是否还有一个 `+`
        val before = charBeforeBlank(code, index)
        return before != prev
    }

    /** [index] 前面紧挨着的标识符（中间允许空白）；不是标识符结尾时返回空串。 */
    private fun wordBefore(code: String, index: Int): String {
        var e = index
        while (e > 0 && code[e - 1].isWhitespace()) e--
        var s = e
        while (s > 0 && (code[s - 1].isLetterOrDigit() || code[s - 1] == '_' || code[s - 1] == '$')) s--
        return code.substring(s, e)
    }

    /** [index] 前面最近的一个非空白字符再往前一个非空白字符；没有时返回空格。 */
    private fun charBeforeBlank(code: String, index: Int): Char {
        var k = index
        while (k > 0 && code[k - 1].isWhitespace()) k--
        var j = k - 1
        while (j > 0 && code[j - 1].isWhitespace()) j--
        return if (j > 0) code[j - 1] else ' '
    }
}
