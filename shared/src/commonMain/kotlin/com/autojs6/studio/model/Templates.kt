package com.autojs6.studio.model

/**
 * Ready-made AutoJs6 6.8.1 native block scripts.
 *
 * Every template emits clean, zero-runtime-bloat AutoJs6 6.8.1 native code
 * (`launchAndWait`, `dismissPopups`, `smartClick`, `clickIfExists`, `clickAny`,
 * `typeInto`, `scrollUntil`, `waitForStable`, `backToApp`).
 */
data class Template(
    val id: String,
    val title: String,
    val summary: String,
    val build: () -> Project
)

object Templates {

    private const val POPUP_TARGETS = "跳过, 关闭, 暂不, 以后再说, 取消, 我知道了"

    val all: List<Template> = listOf(
        Template(
            id = "hello",
            title = "打个招呼（最简单的第一个脚本）",
            summary = "打开微信，弹一句提示。用来确认脚本能跑起来。",
            build = { helloWorld() }
        ),
        Template(
            id = "openAndTap",
            title = "打开 App 并智能点击按钮",
            summary = "打开淘宝、等首页稳定，再智能点击「我的」。改成你自己的文字就能用。",
            build = { openAndTap() }
        ),
        Template(
            id = "waitAndType",
            title = "在搜索框里智能输入并搜索",
            summary = "打开浏览器，清空并填入搜索词后自动提交或点搜索（AutoJs6 6.8.1 原生 typeInto）。",
            build = { searchFlow() }
        ),
        Template(
            id = "repeatSwipe",
            title = "自动往下滑 10 次",
            summary = "适合刷列表、看短视频之类的重复动作。",
            build = { repeatSwipe() }
        ),
        Template(
            id = "generalSignWithGuard",
            title = "通用签到领福利（原生防弹窗）",
            summary = "启动并等待应用就绪、批量关闭遮挡弹窗、智能点击签到并切回目标 App，改包名和按钮字就能复用。",
            build = { generalSignWithGuardFlow() }
        ),
        Template(
            id = "generalBrowseCountdown",
            title = "通用浏览倒计时任务（自动返回）",
            summary = "进入页面上滑浏览、等待时长完成并自动点击返回或回到原 App。",
            build = { generalBrowseCountdownFlow() }
        ),
        Template(
            id = "deepLinkActivityTask",
            title = "深链直达活动页任务",
            summary = "用深链跳过首页弹窗直达活动页，原生清理弹窗并执行签到与浏览任务。",
            build = { deepLinkActivityTaskFlow() }
        ),
        Template(
            id = "jdServiceKit",
            title = "京东服务 · 签到与任务（原生 6.8.1）",
            summary = "深链直达京东服务、原生关闭干扰弹窗、智能点击天天签到与立即签到。",
            build = { jdServiceNativeFlow() }
        ),
        Template(
            id = "jdDynamicTaskLoopKit",
            title = "活动页通用动态刷任务（原生循环）",
            summary = "深链直达活动页后循环识别「去完成/去浏览/领取奖励/开心收下」，浏览停留后自动切回原 App。",
            build = { jdDynamicTaskLoopNativeFlow() }
        ),
        Template(
            id = "jdJoyKit",
            title = "京东 JOY 游记 · 浏览任务（原生 6.8.1）",
            summary = "深链直达 JOY 游记，点击浏览任务等待时长完成后领取奖励并切回。",
            build = { jdJoyNativeFlow() }
        ),
        Template(
            id = "jdChannelKit",
            title = "京东频道 · 领券中心（原生 6.8.1）",
            summary = "启动京东、清理干扰弹窗后进入领券中心执行签到。",
            build = { jdChannelFlow("京东频道 · 领券中心", "领券中心") }
        ),
        Template(
            id = "jd99BaoyouKit",
            title = "京东 9.9 包邮 · 京豆任务（原生 6.8.1）",
            summary = "进入 9.9 包邮频道并智能点击去完成任务。",
            build = { jdChannelFlow("京东 9.9 包邮", "9.9包邮", actionText = "去完成") }
        ),
        Template(
            id = "jdMiaoshaKit",
            title = "京东秒杀 · 天天刮京豆（原生 6.8.1）",
            summary = "进入京东秒杀并精确点击立即刮卡。",
            build = { jdChannelFlow("京东秒杀 · 刮京豆", "京东秒杀", actionText = "立即刮卡") }
        ),
        Template(
            id = "jdAiZhuangbeiKit",
            title = "京东 AI 装备馆 · 签到任务（原生 6.8.1）",
            summary = "深链直达 AI 装备馆，执行天天签到与立即签到。",
            build = { jdDeepLinkSignFlow("AI装备馆", "https://pro.m.jd.com/mall/active/3xhqjGH1w2A3bF9x/index.html") }
        ),
        Template(
            id = "jdJingxiKit",
            title = "京喜自营 · 签到任务（原生 6.8.1）",
            summary = "进入京喜自营，执行立即签到。",
            build = { jdChannelFlow("京喜自营 · 签到", "京喜自营", actionText = "立即签到") }
        ),
        Template(
            id = "jdJiadianKit",
            title = "家电家居 · 签到任务（原生 6.8.1）",
            summary = "深链直达家电家居馆，执行天天签到与立即签到。",
            build = { jdDeepLinkSignFlow("家电家居", "https://pro.m.jd.com/mall/active/4PgpL1xqPSW1sVXCJ/index.html") }
        ),
        Template(
            id = "jdPaipaiKit",
            title = "拍拍二手 · 签到任务（原生 6.8.1）",
            summary = "进入拍拍二手，执行去完成浏览任务。",
            build = { jdChannelFlow("拍拍二手 · 签到", "拍拍二手", actionText = "去完成") }
        ),
        Template(
            id = "jdZhishuKit",
            title = "指数交易 · 领京豆任务（原生 6.8.1）",
            summary = "进入指数交易频道，执行去完成任务。",
            build = { jdChannelFlow("指数交易 · 领豆", "指数交易", actionText = "去完成") }
        ),
        Template(
            id = "jdChannelKaoyanKit",
            title = "京东频道 · 京东校园（原生 6.8.1）",
            summary = "进入京东校园频道自动签到领豆。",
            build = { jdChannelFlow("京东频道 · 京东校园", "京东校园") }
        ),
        Template(
            id = "jdChannelZhishuKit",
            title = "京东频道 · 指数交易简版（原生 6.8.1）",
            summary = "进入指数交易频道快速签到。",
            build = { jdChannelFlow("京东频道 · 指数交易", "指数交易") }
        ),
        Template(
            id = "jdChannelKanyaoKit",
            title = "京东频道 · 看病买药（原生 6.8.1）",
            summary = "进入看病买药频道自动签到领豆。",
            build = { jdChannelFlow("京东频道 · 看病买药", "看病买药") }
        )
    )

    fun byId(id: String): Template? = all.firstOrNull { it.id == id }

    // ---- builders -----------------------------------------------------------
    private fun blank(name: String) = Samples.emptyProject(name)

    private fun Project.withBody(blocks: List<Block>): Project =
        copy(root = root.copy(children = mapOf("body" to blocks)))

    private fun dismissBlock(): Block = newBlock(
        "dismissPopups",
        mapOf(
            "targets" to ParamValue.Text(POPUP_TARGETS),
            "once" to ParamValue.Bool(false),
            "maxRounds" to ParamValue.Num(3.0),
            "timeout" to ParamValue.Num(800.0)
        )
    )

    private fun launchBlock(pkg: String, timeoutMs: Double = 10000.0): Block = newBlock(
        "launchAndWait",
        mapOf(
            "pkg" to ParamValue.Text(pkg),
            "timeout" to ParamValue.Num(timeoutMs),
            "bringToFront" to ParamValue.Bool(true)
        )
    )

    private fun smartClickBlock(by: String, value: String, timeoutMs: Double = 8000.0): Block = newBlock(
        "smartClick",
        mapOf(
            "by" to ParamValue.Text(by),
            "value" to ParamValue.Text(value),
            "timeout" to ParamValue.Num(timeoutMs),
            "climb" to ParamValue.Bool(true),
            "gestureFallback" to ParamValue.Bool(true)
        )
    )

    private fun backToAppBlock(pkg: String, maxTimes: Double = 4.0): Block = newBlock(
        "backToApp",
        mapOf(
            "pkg" to ParamValue.Text(pkg),
            "maxTimes" to ParamValue.Num(maxTimes),
            "delay" to ParamValue.Num(500.0)
        )
    )

    private fun helloWorld(): Project = blank("打招呼").withBody(
        listOf(
            newBlock("comment", mapOf("text" to ParamValue.Text("第一个脚本：打开微信，然后弹一句提示"))),
            newBlock("toast", mapOf("text" to ParamValue.Text("脚本开始啦"))),
            launchBlock("com.tencent.mm", 8000.0),
            newBlock("toast", mapOf("text" to ParamValue.Text("微信已经打开了"))),
            newBlock("comment", mapOf("text" to ParamValue.Text("想改内容？点上面积木里的文字框直接改就行"))),
            newBlock("sleep", mapOf("ms" to ParamValue.Num(2000.0)))
        )
    )

    private fun openAndTap(): Project = blank("打开并点击").withBody(
        listOf(
            newBlock("comment", mapOf("text" to ParamValue.Text("打开淘宝 → 等首页稳定 → 智能点击「我的」"))),
            newBlock("autoWait"),
            launchBlock("com.taobao.taobao", 10000.0),
            dismissBlock(),
            newBlock("waitForStable", mapOf("by" to ParamValue.Text("textContains"), "value" to ParamValue.Text("搜索"), "timeout" to ParamValue.Num(8000.0))),
            smartClickBlock("text", "我的", 5000.0),
            newBlock("toast", mapOf("text" to ParamValue.Text("已经点进去了")))
        )
    )

    private fun searchFlow(): Project = blank("搜索").withBody(
        listOf(
            newBlock("comment", mapOf("text" to ParamValue.Text("把输入内容改成你想搜的词"))),
            newBlock("autoWait"),
            launchBlock("com.android.chrome", 10000.0),
            newBlock(
                "typeInto",
                mapOf(
                    "by" to ParamValue.Text("textContains"),
                    "value" to ParamValue.Text("搜索或输入网址"),
                    "text" to ParamValue.Text("AutoJs6"),
                    "clear" to ParamValue.Bool(true),
                    "submit" to ParamValue.Bool(false),
                    "verify" to ParamValue.Bool(true),
                    "timeout" to ParamValue.Num(5000.0)
                )
            ),
            smartClickBlock("text", "搜索", 5000.0),
            newBlock("sleep", mapOf("ms" to ParamValue.Num(3000.0))),
            newBlock("toast", mapOf("text" to ParamValue.Text("搜完啦")))
        )
    )

    private fun repeatSwipe(): Project = blank("自动下滑").withBody(
        listOf(
            newBlock("comment", mapOf("text" to ParamValue.Text("把「10」改成你要滑的次数"))),
            newBlock("autoWait"),
            newBlock(
                "forRange",
                mapOf("i" to ParamValue.Text("i"), "n" to ParamValue.Num(10.0))
            ).copy(
                children = mapOf(
                    "body" to listOf(
                        newBlock("swipeUpList"),
                        newBlock("sleep", mapOf("ms" to ParamValue.Num(800.0)))
                    )
                )
            ),
            newBlock("toast", mapOf("text" to ParamValue.Text("滑完了")))
        )
    )

    private fun jdServiceNativeFlow(): Project = blank("京东服务 · 签到").withBody(
        listOf(
            newBlock("autoWait"),
            launchBlock("com.jingdong.app.mall"),
            newBlock("openUrl", mapOf("url" to ParamValue.Text("openapp.jdmobile://virtual?params={\"needLogin\":\"0\",\"des\":\"m\",\"category\":\"jump\",\"url\":\"https://pro.m.jd.com/mall/active/jpeZLX5Lb3gpwH98tAaB8Y1HY99/index.html\"}"))),
            newBlock("sleep", mapOf("ms" to ParamValue.Num(2000.0))),
            dismissBlock(),
            smartClickBlock("textContains", "天天签到", 15000.0),
            smartClickBlock("text", "立即签到", 8000.0),
            backToAppBlock("com.jingdong.app.mall"),
            newBlock("toast", mapOf("text" to ParamValue.Text("京东服务签到完成")))
        )
    )

    private fun jdJoyNativeFlow(): Project = blank("京东 JOY 游记 · 浏览任务").withBody(
        listOf(
            newBlock("autoWait"),
            launchBlock("com.jingdong.app.mall"),
            newBlock("openUrl", mapOf("url" to ParamValue.Text("openapp.jdmobile://virtual?params={\"needLogin\":\"0\",\"des\":\"m\",\"category\":\"jump\",\"url\":\"https://pro.m.jd.com/mall/active/3VeB2YCUT4XLVJKWM3W5wXMA7JXG/index.html\"}"))),
            newBlock("sleep", mapOf("ms" to ParamValue.Num(2000.0))),
            dismissBlock(),
            smartClickBlock("textContains", "天降京豆", 15000.0),
            smartClickBlock("textContains", "看10秒领", 8000.0),
            newBlock("swipeUpList"),
            newBlock("sleep", mapOf("ms" to ParamValue.Num(14000.0))),
            newBlock("clickAny", mapOf("targets" to ParamValue.Text("开心收下, 立即返回, 领取奖励"), "by" to ParamValue.Text("textContains"), "timeout" to ParamValue.Num(4000.0))),
            backToAppBlock("com.jingdong.app.mall"),
            newBlock("toast", mapOf("text" to ParamValue.Text("JOY 游记任务完成")))
        )
    )

    private fun jdChannelFlow(title: String, channelDesc: String, actionText: String = "签到"): Project =
        blank(title).withBody(
            listOf(
                newBlock("autoWait"),
                launchBlock("com.jingdong.app.mall"),
                dismissBlock(),
                smartClickBlock("descContains", channelDesc, 12000.0),
                smartClickBlock(if (actionText == "立即刮卡") "text" else "textContains", actionText, 8000.0),
                backToAppBlock("com.jingdong.app.mall"),
                newBlock("toast", mapOf("text" to ParamValue.Text("$title 完成")))
            )
        )

    private fun jdDeepLinkSignFlow(title: String, activeUrl: String): Project =
        blank("$title · 签到").withBody(
            listOf(
                newBlock("autoWait"),
                launchBlock("com.jingdong.app.mall"),
                newBlock("openUrl", mapOf("url" to ParamValue.Text("openapp.jdmobile://virtual?params={\"needLogin\":\"0\",\"des\":\"m\",\"category\":\"jump\",\"url\":\"$activeUrl\"}"))),
                newBlock("sleep", mapOf("ms" to ParamValue.Num(2000.0))),
                dismissBlock(),
                smartClickBlock("textContains", "天天签到", 15000.0),
                smartClickBlock("text", "立即签到", 8000.0),
                backToAppBlock("com.jingdong.app.mall"),
                newBlock("toast", mapOf("text" to ParamValue.Text("$title 签到完成")))
            )
        )

    private fun generalSignWithGuardFlow(): Project =
        blank("通用签到领福利").withBody(
            listOf(
                newBlock("comment", mapOf("text" to ParamValue.Text("把下面包名和「签到」按钮文案改成你要使用的 App 即可复用"))),
                newBlock("autoWait"),
                launchBlock("com.jingdong.app.mall"),
                dismissBlock(),
                newBlock("clickIfExists", mapOf("by" to ParamValue.Text("desc"), "value" to ParamValue.Text("关闭"), "timeout" to ParamValue.Num(800.0))),
                smartClickBlock("textContains", "签到", 10000.0),
                newBlock("sleep", mapOf("ms" to ParamValue.Num(1000.0))),
                backToAppBlock("com.jingdong.app.mall"),
                newBlock("toast", mapOf("text" to ParamValue.Text("通用签到执行完成")))
            )
        )

    private fun generalBrowseCountdownFlow(): Project =
        blank("通用浏览倒计时任务").withBody(
            listOf(
                newBlock("comment", mapOf("text" to ParamValue.Text("适合「浏览 N 秒领奖励」任务：浏览停留并自动返回目标应用"))),
                newBlock("autoWait"),
                launchBlock("com.jingdong.app.mall"),
                dismissBlock(),
                smartClickBlock("textContains", "签到", 10000.0),
                newBlock("swipeUpList"),
                newBlock("sleep", mapOf("ms" to ParamValue.Num(12000.0))),
                newBlock("clickIfExists", mapOf("by" to ParamValue.Text("textContains"), "value" to ParamValue.Text("立即返回"), "timeout" to ParamValue.Num(2000.0))),
                backToAppBlock("com.jingdong.app.mall"),
                newBlock("toast", mapOf("text" to ParamValue.Text("浏览任务完成")))
            )
        )

    private fun deepLinkActivityTaskFlow(): Project =
        blank("深链直达活动页任务").withBody(
            listOf(
                newBlock("comment", mapOf("text" to ParamValue.Text("把深链地址换成活动页链接，可跳过首页弹窗与改版直达目标页"))),
                newBlock("autoWait"),
                launchBlock("com.jingdong.app.mall"),
                newBlock(
                    "openUrl",
                    mapOf("url" to ParamValue.Text("openapp.jdmobile://virtual?params={\"needLogin\":\"0\",\"des\":\"m\",\"category\":\"jump\",\"url\":\"https://pro.m.jd.com/mall/active/jpeZLX5Lb3gpwH98tAaB8Y1HY99/index.html\"}"))
                ),
                newBlock("sleep", mapOf("ms" to ParamValue.Num(2000.0))),
                dismissBlock(),
                smartClickBlock("textContains", "天天签到", 12000.0),
                smartClickBlock("textContains", "去完成", 8000.0),
                newBlock("sleep", mapOf("ms" to ParamValue.Num(12000.0))),
                backToAppBlock("com.jingdong.app.mall"),
                newBlock("toast", mapOf("text" to ParamValue.Text("活动页任务完成")))
            )
        )

    private fun jdDynamicTaskLoopNativeFlow(): Project =
        blank("活动页动态刷任务").withBody(
            listOf(
                newBlock("comment", mapOf("text" to ParamValue.Text("把深链换成目标活动页链接，下方循环自动点「领取奖励/去完成/去浏览」并停留返回"))),
                newBlock("autoWait"),
                launchBlock("com.jingdong.app.mall"),
                newBlock(
                    "openUrl",
                    mapOf("url" to ParamValue.Text("openapp.jdmobile://virtual?params={\"needLogin\":\"0\",\"des\":\"m\",\"category\":\"jump\",\"url\":\"https://pro.m.jd.com/mall/active/jpeZLX5Lb3gpwH98tAaB8Y1HY99/index.html\"}"))
                ),
                newBlock("sleep", mapOf("ms" to ParamValue.Num(2000.0))),
                dismissBlock(),
                newBlock("forRange", mapOf("i" to ParamValue.Text("round"), "n" to ParamValue.Num(8.0))).copy(
                    children = mapOf(
                        "body" to listOf(
                            newBlock("clickAny", mapOf("targets" to ParamValue.Text("领取奖励, 开心收下, 立即领取, 去完成, 去浏览, 逛一逛"), "by" to ParamValue.Text("textContains"), "timeout" to ParamValue.Num(3000.0))),
                            newBlock("sleep", mapOf("ms" to ParamValue.Num(12000.0))),
                            newBlock("clickIfExists", mapOf("by" to ParamValue.Text("textContains"), "value" to ParamValue.Text("立即返回"), "timeout" to ParamValue.Num(1500.0))),
                            backToAppBlock("com.jingdong.app.mall", 3.0)
                        )
                    )
                ),
                newBlock("toast", mapOf("text" to ParamValue.Text("动态刷任务循环结束")))
            )
        )
}
