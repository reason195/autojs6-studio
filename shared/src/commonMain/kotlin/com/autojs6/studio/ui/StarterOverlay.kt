package com.autojs6.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.model.*
import com.autojs6.studio.runtime.projectKey
import com.autojs6.studio.ui.fields.InlineField
import com.autojs6.studio.ui.panes.SmallButton

internal enum class Starter(val title: String, val target: Boolean = true) {
    CLICK("打开应用并点击"), INPUT("填写输入框"), CHECK("循环检查"), POPUP("关闭普通弹窗"),
    OCR("识别屏幕文字", false), SAVE("读取文字并追加到文件"), RETRY("重试检查"), REMINDER("延时提醒", false);

    fun build(pkg: String, text: String, input: String, seconds: Int): Project {
        val wait = ParamValue.Num(seconds.coerceIn(1, 3600) * 1000.0)
        val selector = mapOf("value" to ParamValue.Text(text))
        val body = buildList {
            if (target) {
                add(newBlock("autoWait"))
                if (pkg.isNotBlank()) add(newBlock("launchAndWait", mapOf("pkg" to ParamValue.Text(pkg))))
            }
            when (this@Starter) {
                CLICK, INPUT -> {
                    add(newBlock("expectText", selector + ("timeout" to wait)))
                    add(if (this@Starter == CLICK) newBlock("clickNode", selector)
                        else newBlock("setTextNode", selector + ("text" to ParamValue.Text(input))))
                }
                CHECK -> add(newBlock("forRange").copy(children = mapOf("body" to listOf(
                    newBlock("existsVar", selector), newBlock("logExpr", mapOf("expr" to ParamValue.Text("ok"))),
                    newBlock("sleep", mapOf("ms" to wait))
                ))))
                POPUP -> add(newBlock("dismissPopups", mapOf("targets" to ParamValue.Text(text), "once" to ParamValue.Bool(true))))
                OCR -> {
                    add(newBlock("requestCapture"))
                    add(newBlock("ocrText"))
                    add(newBlock("logExpr", mapOf("expr" to ParamValue.Text("txt"))))
                }
                SAVE -> {
                    add(newBlock("nodeTextVar", selector))
                    add(newBlock("filesWrite", mapOf("content" to ParamValue.Text("t + '\\n'"))))
                }
                RETRY -> add(newBlock("retry").copy(children = mapOf("body" to listOf(
                    newBlock("expectText", selector + ("timeout" to wait))
                ), "catch" to listOf(newBlock("log", mapOf("text" to ParamValue.Text("页面尚未就绪")))))))
                REMINDER -> {
                    add(newBlock("sleep", mapOf("ms" to wait)))
                    add(newBlock("toast", mapOf("text" to ParamValue.Text(input))))
                }
            }
        }
        return Samples.emptyProject(title).copy(root = Project.rootBlock().copy(children = mapOf("body" to body)))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StarterOverlay(state: StudioState) {
    var template by remember { mutableStateOf(Starter.CLICK) }
    var pkg by remember { mutableStateOf("") }
    var text by remember(template) { mutableStateOf(if (template == Starter.POPUP) "关闭" else "") }
    var input by remember(template) { mutableStateOf("") }
    var seconds by remember { mutableStateOf("5") }
    val needsInput = template in listOf(Starter.INPUT, Starter.REMINDER)
    val timed = template in listOf(Starter.CLICK, Starter.INPUT, Starter.CHECK, Starter.RETRY, Starter.REMINDER)
    val valid = (!template.target || text.isNotBlank()) && (!needsInput || input.isNotBlank()) &&
        (!timed || (seconds.toIntOrNull() ?: 0) in 1..3600)
    val project = remember(template, pkg, text, input, seconds) {
        template.build(pkg.trim(), text.trim(), input, seconds.toIntOrNull() ?: 5)
    }
    OverlayFrame("场景模板", "生成前会将原工程存入项目库", { state.overlay = Overlay.NONE }) { mod ->
        Column(mod.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("离线练习", color = Palette.text, fontSize = 14.sp)
            SmallButton("新建三步练习 · 有操作提示") { state.startPractice() }
            Text("常用模板", color = Palette.text, fontSize = 14.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Starter.entries.forEach { kind -> SmallButton(kind.title, primary = template == kind) { template = kind } }
            }
            if (template.target) {
                InlineField(pkg, { pkg = it }, Modifier.fillMaxWidth(), "应用包名（留空表示当前页面）")
                InlineField(text, { text = it }, Modifier.fillMaxWidth(), "页面上的控件文字")
            }
            if (needsInput) InlineField(input, { input = it }, Modifier.fillMaxWidth(), "要输入或提示的内容，请勿填写密码")
            if (timed) {
                Text("等待秒数（1–3600）", color = Palette.text)
                InlineField(seconds, { seconds = it }, Modifier.fillMaxWidth())
            }
            Text("流程预览", color = Palette.text, fontSize = 15.sp)
            project.root.children["body"].orEmpty().forEachIndexed { i, b ->
                Text("${i + 1}   ${Catalog.filledName(Catalog.byType(b.type)!!, b.params)}", color = Palette.textDim, fontSize = 13.sp)
            }
            SmallButton("生成到新画布", primary = true, enabled = valid && !state.running) {
                if (state.startNewProject(project)) state.mobileSheet = MobileSheet.CANVAS
            }
        }
    }
}

@Composable
internal fun PracticeHint(state: StudioState) {
    if (state.practiceKey.isEmpty() || state.practiceKey != projectKey(state.repo.current)) return
    val first = state.repo.current.root.children["body"]?.firstOrNull()
    val edit = first?.params?.get("text")?.asText() == "你好，AutoJs6！"
    val connect = state.deviceStatusLevel != "ok"
    Row(Modifier.fillMaxWidth().background(Palette.accentSoft).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(when {
            edit -> "1/3  修改第一块的提示文字"
            connect -> "2/3  连接运行脚本的手机"
            else -> "3/3  运行并检查手机日志"
        }, color = Palette.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
        QuietTextAction(if (edit) "编辑" else if (connect) "连接" else "去运行") {
            when {
                edit -> { state.repo.select(first.id); state.inspectingId = first.id }
                connect -> state.connectThen(AfterConnect.CANVAS)
                else -> state.showPane(Pane.RUN)
            }
        }
        QuietTextAction("结束") { state.practiceKey = "" }
    }
}
