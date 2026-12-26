package com.autojs6.studio.catalog

import com.autojs6.studio.model.Block
import com.autojs6.studio.model.ParamValue

/**
 * 成功条件积木：动作之后确认页面真的进了预期状态。
 *
 * 放在独立文件里注册（[register]），避免继续撑大 [Catalog]；分类沿用「UI 无障碍」，
 * 因为它的定位方式和等待类积木完全一致。
 */
internal object CatalogRunDebug {

    fun register(def: (String, String, String, List<ParamDef>, List<SlotDef>, (Block, GenContext) -> String) -> Unit) {
        def(
            "expectText",
            "ui",
            "确认成功：出现 {value}（{timeout}ms）",
            listOf(
                ParamDef("by", "定位方式", ParamKind.SELECT, ParamValue.Text("text"), Catalog.BY),
                ParamDef("value", "值", ParamKind.TEXT, ParamValue.Text("已完成")),
                ParamDef("timeout", "最多等待", ParamKind.NUMBER, ParamValue.Num(6000.0)),
                ParamDef(
                    "onFail", "没出现时", ParamKind.SELECT, ParamValue.Text("stop"),
                    listOf(
                        SelectOption("stop", "视为失败，停止脚本"),
                        SelectOption("warn", "只记警告，继续执行")
                    )
                )
            ),
            emptyList()
        ) { b, c ->
            val n = c.newVar("expect")
            // 与 waitText / clickNode 保持一致：非正数按 6000ms 处理，避免 findOne(0) 在 AutoJs6 里语义不同。
            val t = c.num(b, "timeout").toLong().let { if (it <= 0) 6000 else it }
            val v = c.str(b, "value")
            val fail = if (c.str(b, "onFail") == "warn") {
                "log(\"成功条件未满足（继续执行）: \" + " + c.quote(v) + ");"
            } else {
                "throw new Error(\"成功条件未满足: \" + " + c.quote(v) + ");"
            }
            "let $n = ${c.selector(b)}.findOne($t);\n" +
                "if ($n) {\n  log(\"成功条件满足: \" + ${c.quote(v)});\n} else {\n  $fail\n}"
        }
    }
}
