package com.autojs6.studio

import com.autojs6.studio.runtime.Aj6KitRuntime
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context
import org.mozilla.javascript.EvaluatorException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject

/**
 * 轻量级 JS 语法校验与 Aj6KitRuntime 护栏语义测试工具（零假页面状态机）。
 *
 * - [assertParses]：仅用 Rhino `compileString` 校验生成脚本在目标 ES6 语法下的合法性，不执行任何假设备状态机；
 * - [runKitWithStubs]：为 `Aj6KitRuntime` 护栏语义测试提供极简无状态回调桩，支持通过原生全局函数覆盖
 *   或 `Kit.configure({...})` 注入时钟、OCR、单次查询节点等桩实现。
 */
object JsSyntaxTestHelper {

    data class StubNode(
        val text: String = "",
        val desc: String = "",
        val clickable: Boolean = true,
        val left: Int = 100,
        val top: Int = 400,
        val right: Int = 400,
        val bottom: Int = 480
    )

    data class KitStubRunResult(
        val status: String,
        val error: String?,
        val logs: List<String>,
        val clockMs: Long,
        val backCalls: Int,
        val clickCalls: Int
    )

    /** 仅解析编译 JS 语法，发现语法错误直接失败并指出行号。 */
    fun assertParses(js: String, sourceName: String = "generated.js") {
        val cx = Context.enter()
        try {
            cx.isInterpretedMode = true
            cx.languageVersion = Context.VERSION_ES6
            cx.compileString(js, sourceName, 1, null)
        } catch (e: EvaluatorException) {
            throw AssertionError("JS 语法解析失败（$sourceName 行 ${e.lineNumber()}）：${e.details()}", e)
        } finally {
            Context.exit()
        }
    }

    private class TestExitSignal : RuntimeException("kit-test-exit")

    /**
     * 在干净的 Rhino 作用域内运行 `Aj6KitRuntime` 相关脚本（无假京东屏/假状态机）。
     *
     * 说明：
     * - [script] 若已包含 `Aj6KitRuntime.SOURCE`（如 `CodeGen.code(proj)`），设 [prependKitSource] = false；
     * - 全局基础函数（`sleep`/`back`/`currentActivity`/`textContains` 等）挂在全局作用域，以便测试脚本
     *   既可以直接覆盖全局函数（测试 `PRIM.call` 的 `kitRethrowStop` 重抛路径），也可以使用 `Kit.configure(...)`；
     * - `Kit` 定义完成后会自动通过 `Kit.configure({ now, logLine })` 接入虚拟时钟与日志收集器（若脚本包含 `Kit`）。
     */
    fun runKitWithStubs(
        script: String,
        prependKitSource: Boolean = false,
        currentPackage: String = "com.example.app",
        currentActivity: String = "MainActivity",
        nodes: List<StubNode> = emptyList(),
        configureJs: String = ""
    ): KitStubRunResult {
        val logs = mutableListOf<String>()
        val initialClockMs = 10_000L
        var clockMs = initialClockMs
        var backCalls = 0
        var clickCalls = 0

        val cx = Context.enter()
        try {
            cx.isInterpretedMode = true
            cx.languageVersion = Context.VERSION_ES6
            val scope = cx.initStandardObjects() as ScriptableObject
            val fnProto = ScriptableObject.getFunctionPrototype(scope)

            fun newJsObj(): ScriptableObject = cx.newObject(scope) as ScriptableObject

            fun putFn(target: ScriptableObject, name: String, body: (Array<Any>) -> Any?) {
                ScriptableObject.putProperty(target, name, object : BaseFunction(scope, fnProto) {
                    override fun call(c: Context?, s: Scriptable?, t: Scriptable?, args: Array<Any>?): Any? {
                        return body(args ?: emptyArray())
                    }
                })
            }

            fun makeNodeObj(n: StubNode): ScriptableObject {
                val obj = newJsObj()
                putFn(obj, "text") { n.text }
                putFn(obj, "desc") { n.desc }
                putFn(obj, "clickable") { n.clickable }
                putFn(obj, "bounds") {
                    newJsObj().apply {
                        ScriptableObject.putProperty(this, "left", n.left)
                        ScriptableObject.putProperty(this, "top", n.top)
                        ScriptableObject.putProperty(this, "right", n.right)
                        ScriptableObject.putProperty(this, "bottom", n.bottom)
                    }
                }
                return obj
            }

            fun makeQueryResult(matched: List<StubNode>): ScriptableObject {
                val q = newJsObj()
                putFn(q, "exists") { matched.isNotEmpty() }
                putFn(q, "findOnce") { matched.firstOrNull()?.let { makeNodeObj(it) } }
                putFn(q, "findOne") { matched.firstOrNull()?.let { makeNodeObj(it) } }
                putFn(q, "find") {
                    val col = newJsObj()
                    val list = matched.map { makeNodeObj(it) }
                    putFn(col, "size") { list.size }
                    putFn(col, "get") { args ->
                        val idx = (args.firstOrNull() as? Number)?.toInt() ?: 0
                        list.getOrNull(idx)
                    }
                    col
                }
                return q
            }

            // 全局基础对象
            val autoObj = newJsObj()
            putFn(autoObj, "waitFor") { null }
            ScriptableObject.putProperty(scope, "auto", autoObj)

            val deviceObj = newJsObj()
            ScriptableObject.putProperty(deviceObj, "width", 1080)
            ScriptableObject.putProperty(deviceObj, "height", 2400)
            ScriptableObject.putProperty(scope, "device", deviceObj)

            val consoleObj = newJsObj()
            putFn(consoleObj, "log") { args -> logs += args.joinToString(" ") { Context.toString(it) }; null }
            putFn(consoleObj, "info") { args -> logs += args.joinToString(" ") { Context.toString(it) }; null }
            putFn(consoleObj, "warn") { args -> logs += args.joinToString(" ") { Context.toString(it) }; null }
            putFn(consoleObj, "error") { args -> logs += args.joinToString(" ") { Context.toString(it) }; null }
            ScriptableObject.putProperty(scope, "console", consoleObj)

            val appObj = newJsObj()
            putFn(appObj, "launch") { true }
            putFn(appObj, "launchPackage") { true }
            putFn(appObj, "openUrl") { true }
            ScriptableObject.putProperty(scope, "app", appObj)

            val filesObj = newJsObj()
            putFn(filesObj, "write") { null }
            putFn(filesObj, "append") { null }
            putFn(filesObj, "ensureDir") { true }
            ScriptableObject.putProperty(scope, "files", filesObj)

            val imagesObj = newJsObj()
            putFn(imagesObj, "captureScreen") {
                newJsObj().apply {
                    ScriptableObject.putProperty(this, "width", 1080)
                    ScriptableObject.putProperty(this, "height", 2400)
                    putFn(this, "recycle") { null }
                }
            }
            putFn(imagesObj, "clip") { args ->
                val w = (args.getOrNull(3) as? Number)?.toInt() ?: 1080
                val h = (args.getOrNull(4) as? Number)?.toInt() ?: 2400
                newJsObj().apply {
                    ScriptableObject.putProperty(this, "width", w)
                    ScriptableObject.putProperty(this, "height", h)
                    putFn(this, "recycle") { null }
                }
            }
            putFn(imagesObj, "requestScreenCapture") { true }
            ScriptableObject.putProperty(scope, "images", imagesObj)

            val ocrObj = newJsObj()
            putFn(ocrObj, "detect") { cx.newArray(scope, 0) }
            ScriptableObject.putProperty(scope, "ocr", ocrObj)

            // 全局基础函数（挂在 scope 上，测试脚本可直接重赋覆盖）
            putFn(scope, "log") { args -> logs += args.joinToString(" ") { Context.toString(it) }; null }
            putFn(scope, "toast") { args -> logs += args.joinToString(" ") { Context.toString(it) }; null }
            putFn(scope, "sleep") { args ->
                val ms = (args.firstOrNull() as? Number)?.toLong() ?: 0L
                if (ms > 0L) clockMs += ms
                null
            }
            putFn(scope, "currentPackage") { currentPackage }
            putFn(scope, "currentActivity") { currentActivity }
            putFn(scope, "back") { backCalls++; true }
            putFn(scope, "home") { true }
            putFn(scope, "click") { clickCalls++; true }
            putFn(scope, "longClick") { true }
            putFn(scope, "swipe") { true }
            putFn(scope, "exit") { throw TestExitSignal() }
            putFn(scope, "__testNow") { clockMs.toDouble() }
            putFn(scope, "__testLogLine") { args ->
                logs += args.joinToString(" ") { Context.toString(it) }
                null
            }
            putFn(scope, "assert") { args ->
                val ok = Context.toBoolean(args.firstOrNull())
                if (!ok) {
                    val msg = args.getOrNull(1)?.let { Context.toString(it) } ?: "assertion failed"
                    throw IllegalStateException("断言失败: $msg")
                }
                true
            }

            // 控件查询函数（仅匹配调用方显式传入的 nodes，无任何隐式假屏）
            putFn(scope, "text") { args ->
                val q = args.firstOrNull()?.let { Context.toString(it) }.orEmpty()
                makeQueryResult(nodes.filter { it.text == q })
            }
            putFn(scope, "textContains") { args ->
                val q = args.firstOrNull()?.let { Context.toString(it) }.orEmpty()
                makeQueryResult(nodes.filter { q.isEmpty() || it.text.contains(q) })
            }
            putFn(scope, "desc") { args ->
                val q = args.firstOrNull()?.let { Context.toString(it) }.orEmpty()
                makeQueryResult(nodes.filter { it.desc == q })
            }
            putFn(scope, "descContains") { args ->
                val q = args.firstOrNull()?.let { Context.toString(it) }.orEmpty()
                makeQueryResult(nodes.filter { q.isEmpty() || it.desc.contains(q) })
            }
            putFn(scope, "className") { makeQueryResult(nodes) }
            putFn(scope, "classNameMatches") { makeQueryResult(nodes) }

            val hookCode = """
                if (typeof Kit === 'object' && typeof Kit.configure === 'function') {
                    Kit.configure({ now: __testNow, logLine: __testLogLine });
                }
                $configureJs
            """.trimIndent()

            val fullScript = if (prependKitSource) {
                Aj6KitRuntime.SOURCE + "\n" + hookCode + "\n" + script
            } else {
                // 若脚本自带 Aj6KitRuntime.SOURCE（例如 CodeGen.code(proj)），在 Kit.boot 之前注入时钟与日志钩子
                val bootMarker = "var \$kit = Kit.boot("
                val idx = script.indexOf(bootMarker)
                if (idx >= 0) {
                    script.substring(0, idx) + "\n" + hookCode + "\n" + script.substring(idx)
                } else {
                    script + "\n" + hookCode
                }
            }

            cx.evaluateString(scope, fullScript, "kit_stub_test.js", 1, null)
            return KitStubRunResult(
                status = "finished",
                error = null,
                logs = logs.toList(),
                clockMs = clockMs - initialClockMs,
                backCalls = backCalls,
                clickCalls = clickCalls
            )
        } catch (_: TestExitSignal) {
            return KitStubRunResult(
                status = "exited",
                error = null,
                logs = logs.toList(),
                clockMs = clockMs - initialClockMs,
                backCalls = backCalls,
                clickCalls = clickCalls
            )
        } catch (e: Throwable) {
            return KitStubRunResult(
                status = "error",
                error = e.message ?: e.toString(),
                logs = logs.toList(),
                clockMs = clockMs - initialClockMs,
                backCalls = backCalls,
                clickCalls = clickCalls
            )
        } finally {
            Context.exit()
        }
    }
}
