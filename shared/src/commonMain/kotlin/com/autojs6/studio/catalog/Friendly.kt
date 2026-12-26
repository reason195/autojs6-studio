package com.autojs6.studio.catalog

/**
 * Plain-language help for people who have never written code.
 *
 * The catalogue is written for people who already know AutoJs6 terms such as 「遍历」「断言」
 * 「无障碍服务」. A beginner needs three things instead: what the block *does* in everyday words,
 * which blocks they should start with, and what the parameters mean. This file holds that layer
 * so the block definitions stay untouched and the copy can be edited independently.
 */
object Friendly {

    /** Blocks a beginner should see first, in the order they are usually useful. */
    val starterBlocks: List<String> = listOf(
        "launchAndWait", "openUrl", "dismissPopups", "smartClick", "typeInto",
        "scrollUntil", "waitForStable", "backToApp", "sleep", "toast"
    )

    /** Categories in beginner-friendly order with plain names. */
    data class FriendlyCategory(val id: String, val simpleName: String, val hint: String, val forBeginners: Boolean)

    val categories: List<FriendlyCategory> = listOf(
        FriendlyCategory("flow", "基本操作", "等待、重复、如果…就…", true),
        FriendlyCategory("app", "打开 App / 网页", "启动应用、打开链接", true),
        FriendlyCategory("ui", "点击和输入", "在屏幕上点按钮、填内容", true),
        FriendlyCategory("gesture", "滑动和按键", "滑动屏幕、按返回键", true),
        FriendlyCategory("kit", "旧版护栏（兼容保留）", "兼容保留的旧版护栏脚本", false),
        FriendlyCategory("vision", "看图 / 认字", "截图、找图、识别文字", false),
        FriendlyCategory("data", "文件 / 网络", "存数据、发请求", false),
        FriendlyCategory("debug", "调试工具", "检查脚本哪里出错", false),
        FriendlyCategory("module", "我的模块", "把一段操作打包复用", false),
        FriendlyCategory("raw", "原生代码", "从 .js 脚本导入、暂时无法变成积木的代码", false)
    )

    fun categoryName(id: String): String =
        categories.firstOrNull { it.id == id }?.simpleName ?: id

    fun isBeginnerCategory(id: String): Boolean =
        categories.firstOrNull { it.id == id }?.forBeginners ?: false

    /** 积木库分类标题：人话名在前、目录里的原名在后；两者相同（或没有对应项）时只显示原名。 */
    fun categoryTitle(id: String, technicalName: String): String {
        val plain = categories.firstOrNull { it.id == id }?.simpleName ?: return technicalName
        return if (plain == technicalName) technicalName else "$plain · $technicalName"
    }

    /** One sentence, no jargon, saying what this block actually does. */
    fun describe(type: String): String = descriptions[type] ?: ""

    /** Plain explanation of each parameter, shown under the field in beginner mode. */
    fun paramHint(type: String, key: String): String =
        paramHints[type]?.get(key) ?: ""

    private val descriptions: Map<String, String> = mapOf(
        // 基本操作
        "comment" to "写一句给自己看的备注，不会执行任何操作",
        "autoWait" to "先等手机的「无障碍」功能准备好，后面的点击才认得准",
        "consoleShow" to "把脚本的运行过程显示成一个浮动窗口",
        "log" to "在日志里记一行字，方便你看脚本跑到哪了",
        "logExpr" to "把一段计算结果记到日志里（高级）",
        "toast" to "在屏幕下方弹一句提示，一两秒后自动消失",
        "sleep" to "停下来等一会儿，等页面加载完再继续",
        "varSet" to "记住一个值，后面可以反复用（高级）",
        "varAssign" to "改掉之前记住的值（高级）",
        "if" to "如果条件成立，就做里面的操作",
        "forRange" to "把里面的操作重复做几次",
        "forOf" to "把里面的操作对清单里每一项都做一遍（高级）",
        "whileGuard" to "一直重复，直到条件满足，并设一个次数上限防止卡死",
        "tryCatch" to "试着做这些操作，万一出错就执行另一段，不至于整个脚本崩掉",
        "funcDef" to "定义一段可以反复调用的操作（高级）",
        "funcCall" to "执行前面定义好的那段操作（高级）",
        "exitScript" to "立刻结束整个脚本",
        "retry" to "失败了就再试几次，每次间隔一会儿",
        "flowWhenPresent" to "只要屏幕上出现某个控件，就执行里面这段操作",
        "flowRepeatUntil" to "重复执行一段操作，直到屏幕上出现指定控件才停下",

        // 打开 App / 网页
        "launchPackage" to "打开一个 App，然后等它加载",
        "openUrl" to "用浏览器或 App 打开一个网址",
        "killApp" to "关掉某个 App",
        "currentPkgVar" to "记下当前正在用的是哪个 App（高级）",
        "waitForPackage" to "等某个 App 打开完成（高级）",
        "keepScreenOn" to "让屏幕别自动熄灭，适合跑很久的脚本",
        "vibrate" to "让手机震动一下",
        "clipSet" to "把一段文字复制到剪贴板",
        "clipGet" to "把剪贴板里的文字读出来（高级）",
        "panguSpace" to "自动在中英文和数字之间加上标准空格，让排版更整齐（AutoJs6 6.8+）",
        "shellCmd" to "执行一条系统命令（高级，可能没权限）",

        // 护栏安全脚本
        "kitBoot" to "启动安全护栏：遇到安全验证或支付结算页时自动暂停等待人工处理，并避开屏幕底部误触区",
        "kitLaunch" to "安全拉起目标 App 并确认已在前台",
        "kitEnsureForeground" to "如果中途跳到了其他 App，自动把目标 App 拉回前台再继续",
        "kitOpenDeepLink" to "通过深链直达活动页，避开首页入口变动",
        "kitGuard" to "检查当前是否触发风控、误入危险页或总时长超时",
        "kitWaitFor" to "只等待真正在屏幕可见区域内的控件出现（忽略屏幕外控件）",
        "kitClick" to "按控件正中心安全点击，自动避开屏幕底部误触区与隐藏控件",
        "kitWaitCountdown" to "自动等待页面倒计时归零，并多留 2 秒余量再返回，防止浏览时长不够",
        "kitSwipeUp" to "用护栏引擎把列表上滑一屏，自动清空控件缓存，避免紧接查找读到滑屏前旧画面",
        "kitSwipe" to "用护栏引擎按坐标滑动屏幕并立即刷新控件缓存",
        "kitBack" to "用护栏引擎按返回键并清空缓存，可选自动关闭「确定离开/残忍离开」挽留弹窗",
        "kitBackToBean" to "自动从浏览/视频/商品落地页退回活动任务页，自动处理挽留弹窗和跨 App 切回",
        "kitTaskLoop" to "动态扫描当前屏幕的通用任务与领奖按钮，自动读浏览时长、等倒计时返回并滑屏续做",
        "kitFinish" to "汇总本次执行结果：只有标记为未完成的任务才会提示警告",

        // AutoJs6 6.8.1 原生 Toolkit / Flow / Selector
        "smartClick" to "自动等待控件、向上找可点击父级并智能点击，不可点时手势兜底（AutoJs6 6.8.1 原生）",
        "clickIfExists" to "控件出现就点击，没出现也不报错，适合随手关弹窗（AutoJs6 6.8.1 原生）",
        "clickAny" to "多个候选按钮谁先出现就点谁，适合不同版本文案的兼容（AutoJs6 6.8.1 原生）",
        "scrollUntil" to "自动滚动列表直到找到指定控件，到底自动停下（AutoJs6 6.8.1 原生）",
        "typeInto" to "清空输入框、填入内容并校验结果，可选自动提交（AutoJs6 6.8.1 原生）",
        "dismissPopups" to "批量关闭开屏广告、升级提示等干扰弹窗（AutoJs6 6.8.1 原生）",
        "waitForStable" to "等待控件位置和内容稳定后再继续，防止动画期间点偏（AutoJs6 6.8.1 原生）",
        "waitForGone" to "等待加载转圈或遮罩层消失后再继续（AutoJs6 6.8.1 原生）",
        "launchAndWait" to "启动应用并自动等到它真正进入前台就绪（AutoJs6 6.8.1 原生）",
        "backUntil" to "反复按返回键直到屏幕上重新出现指定标志（AutoJs6 6.8.1 原生）",
        "backToApp" to "跨 App 跳走后，自动连续返回直到回到目标应用（AutoJs6 6.8.1 原生）",
        "toggleNode" to "把某个开关切换成指定状态（已处于目标状态则不重复点，AutoJs6 6.8.1 原生）",
        "selectClick" to "用 AutoJs6 6.8.1 字符串选择器（select）一行组合条件并智能点击",
        "agentResult" to "向 AutoJs6 6.8.1 MCP / Agent 上报结构化 JSON 执行结果",

        // 点击和输入
        "waitText" to "等屏幕上出现某段文字，出现了再继续",
        "expectText" to "做完一步后确认屏幕上真的出现了预期结果，没出现就当成失败停下（成功条件）",
        "clickNode" to "点击屏幕上写着某段文字的按钮",
        "longClickNode" to "长按屏幕上写着某段文字的按钮",
        "setTextNode" to "在一个输入框里填上内容",
        "nodeTextVar" to "读出一个控件上的文字（高级）",
        "existsVar" to "判断屏幕上有没有某个东西（高级）",
        "scrollNode" to "把某个列表向上或向下滚动",
        "pressBack" to "按一下手机的返回键",
        "pressHome" to "回到手机桌面",
        "coordClick" to "点击屏幕上的某个具体位置（换个手机可能就点偏了）",

        // 滑动和按键
        "swipe" to "从一处滑到另一处",
        "swipeUpList" to "把列表向上滑一屏（看下面的内容）",
        "edgeBackGesture" to "从屏幕左边缘右滑，切回上一个 App",
        "pressKey" to "按一个系统按键，比如返回、Home",

        // 看图 / 认字
        "requestCapture" to "申请截屏权限，后面的找图要用",
        "findImage" to "在屏幕上找一张小图的位置（需要先截好模板图）",
        "findColor" to "在屏幕上找一个指定颜色的位置（需要先申请截屏）",
        "findMultiColors" to "按主色和周围偏移点组合精准找色（需要先申请截屏）",
        "ocrText" to "把屏幕上的文字识别出来（需手机支持文字识别服务）",
        "ocrSelect" to "选择更合适的文字识别引擎来读取屏幕文字（AutoJs6 6.8+）",
        "barcodeDetect" to "识别屏幕上的二维码或条形码（需安装条码识别插件）",
        "yoloDetect" to "用本地视觉模型识别屏幕上的图标或物体（需安装目标检测插件和模型目录）",
        "saveScreen" to "截屏并保存成图片",

        // 文件 / 网络
        "filesWrite" to "把内容写进手机里的一个文件",
        "filesRead" to "读出手机里某个文件的内容",
        "filesExistsVar" to "判断某个文件在不在（高级）",
        "storagePut" to "把一个小数据存起来，下次还能读到",
        "storageGet" to "把之前存的小数据读出来",
        "httpGet" to "向指定网址发起请求并读取返回内容（高级，需了解网络接口）",
        "httpPostJson" to "向指定网址提交结构化数据（高级，需了解网络接口）",
        "threadStart" to "让这段操作在后台同时跑（高级）",

        // 调试工具
        "assertBlock" to "检查某个条件是否成立，不成立就报错停下",
        "timerStart" to "开始计时（高级）",
        "timerLap" to "输出从开始到现在用了多久（高级）",
        "dumpUi" to "把当前屏幕上有哪些控件列出来，用来排查点不到的原因",

        // 模块
        "moduleCall" to "执行你自己打包好的那段操作",

        // 原生代码
        "rawJs" to "从你的 .js 脚本原样搬过来的代码；能运行，但暂时不能在画布上改参数"
    )

    private val paramHints: Map<String, Map<String, String>> = mapOf(
        "clickNode" to mapOf(
            "value" to "按钮上写的字，比如「立即领取」",
            "by" to "按什么来认这个按钮（一般用「文本」或「文本包含」就行）",
            "expr" to "高级自定义选择器（留空则按上面的「定位方式」和「值」查找）",
            "timeout" to "最多等多久去找它（毫秒，1000 = 1 秒；填 0 表示只找一次不等）",
            "compass" to "找不到目标本身时，可先找旁边固定文字再偏移（如 p2 向上两级，k 找可点击父级）"
        ),
        "waitText" to mapOf(
            "by" to "按什么来认这个控件（文本、描述或编号）",
            "value" to "要等的文字",
            "timeout" to "最多等多久（毫秒，1000 = 1 秒）"
        ),
        "expectText" to mapOf(
            "by" to "按什么来认这个结果（文本、描述或编号）",
            "value" to "成功时应该出现的文字，比如「签到成功」",
            "timeout" to "最多等多久（毫秒，1000 = 1 秒）",
            "onFail" to "等不到时：停下并报错，还是只记一条警告继续往下跑"
        ),
        "setTextNode" to mapOf(
            "by" to "按什么来认这个输入框",
            "value" to "输入框上提示的文字或说明",
            "text" to "要填进去的内容"
        ),
        "longClickNode" to mapOf(
            "by" to "按什么来认这个按钮",
            "value" to "按钮上写的字",
            "timeout" to "最多等多久（毫秒）"
        ),
        "scrollNode" to mapOf(
            "dir" to "向前/下翻动，还是向后/上翻动",
            "value" to "要滚动的那个区域上的文字",
            "times" to "连续滚动几次"
        ),
        "coordClick" to mapOf(
            "x" to "屏幕横向像素位置（从左往右）",
            "y" to "屏幕纵向像素位置（从上往下）"
        ),
        "pressKey" to mapOf("key" to "要模拟按下的系统按键"),
        "launchPackage" to mapOf(
            "pkg" to "App 的包名，比如京东是 com.jingdong.app.mall",
            "wait" to "打开后等多久再往下走（毫秒，1000 = 1 秒）"
        ),
        "openUrl" to mapOf("url" to "完整网址或应用深链（如 https:// 或应用跳转协议）"),
        "killApp" to mapOf("pkg" to "要关闭的 App 包名"),
        "waitForPackage" to mapOf(
            "pkg" to "等待打开的 App 包名",
            "timeout" to "最多等多久（毫秒）"
        ),
        "sleep" to mapOf("ms" to "等多久，1000 = 1 秒"),
        "vibrate" to mapOf("ms" to "震动持续多久（毫秒）"),
        "clipSet" to mapOf("text" to "要放进剪贴板的文字"),
        "panguSpace" to mapOf(
            "var" to "把排版后的结果存到哪个变量里",
            "text" to "需要自动加空格的原文本"
        ),
        "shellCmd" to mapOf(
            "var" to "命令输出存到哪个变量",
            "cmd" to "要执行的 Shell 命令",
            "root" to "是否以 Root 权限执行（普通未 Root 手机请勿勾选）"
        ),
        "toast" to mapOf("text" to "要提示的那句话"),
        "log" to mapOf("text" to "要记下来的内容"),
        "comment" to mapOf("text" to "给自己的备注"),
        "keepScreenOn" to mapOf("ms" to "保持多久，1800000 = 30 分钟"),
        "swipe" to mapOf(
            "x1" to "起点横坐标", "y1" to "起点纵坐标",
            "x2" to "终点横坐标", "y2" to "终点纵坐标",
            "dur" to "滑动用多久（毫秒）"
        ),
        "if" to mapOf("cond" to "判断条件，成立时执行「那么」，不成立时执行「否则」"),
        "forRange" to mapOf("i" to "记录当前第几次的变量名", "n" to "一共重复几次"),
        "forOf" to mapOf("item" to "每次取出的单个元素叫什么名字", "list" to "要逐项遍历的列表"),
        "whileGuard" to mapOf("cond" to "继续循环的条件", "max" to "最多重复几次，防止死循环卡死"),
        "retry" to mapOf("times" to "失败后最多重试几次", "delay" to "每次重试之间等几毫秒"),
        "flowWhenPresent" to mapOf(
            "by" to "按什么方式识别控件",
            "value" to "屏幕上出现这段文字时触发里面的操作",
            "timeout" to "最多等几毫秒（填 0 表示只检查当前画面）"
        ),
        "flowRepeatUntil" to mapOf(
            "by" to "按什么方式识别终止控件",
            "value" to "看到这段文字就停下",
            "max" to "最多重复几轮（兜底上限）",
            "gapMs" to "每轮之间停顿几毫秒"
        ),
        "kitBoot" to mapOf(
            "pkg" to "目标 App 的包名，跑偏时会自动拉回",
            "name" to "任务名称，会显示在日志和结束提示里",
            "maxRuntimeMs" to "整个脚本最长运行多久（毫秒，600000 = 10 分钟）",
            "policyJson" to "高级护栏策略（普通使用留空即可）"
        ),
        "kitEnsureForeground" to mapOf("waitMs" to "切回目标 App 最多等几毫秒"),
        "kitOpenDeepLink" to mapOf("url" to "活动页的深链地址，可直接跳过首页弹窗"),
        "kitWaitFor" to mapOf(
            "by" to "按文本还是按控件描述查找",
            "match" to "「包含」适合带后缀文案，「精确等于」防误点",
            "value" to "要等待出现的按钮或文字",
            "timeoutMs" to "最多等多久（毫秒）"
        ),
        "kitClick" to mapOf(
            "by" to "按文本还是按控件描述查找",
            "match" to "「包含」适合带后缀文案，「精确等于」防误点",
            "value" to "要点击的按钮文字",
            "compass" to "文字本身点不到时，可填相对路径（如 p2 向上两级）"
        ),
        "kitWaitCountdown" to mapOf(
            "minDwellSec" to "如果页面没显示倒计时数字，保底停留几秒",
            "graceSec" to "倒计时归零后再多等几秒，防止时长不足"
        ),
        "kitSwipe" to mapOf(
            "x1" to "起点横向位置",
            "y1" to "起点纵向位置",
            "x2" to "终点横向位置",
            "y2" to "终点纵向位置",
            "dur" to "滑动耗时（毫秒）"
        ),
        "kitBack" to mapOf("dismissLeave" to "勾选后返回时会自动点掉「确定离开/残忍离开」等挽留弹窗"),
        "kitBackToBean" to mapOf("tries" to "最多连续尝试返回几次（默认 4 次）"),
        "kitTaskLoop" to mapOf(
            "taskButtons" to "用逗号分隔的通用任务按钮文案，如 去完成,去浏览,逛一逛",
            "claimButtons" to "用逗号分隔的领奖/弹窗按钮文案，如 领取奖励,开心收下",
            "maxRounds" to "最多循环做几轮任务（兜底上限）",
            "defaultDwellSec" to "任务未标注时长时的保底停留秒数",
            "graceSec" to "倒计时归零后多停几秒余量"
        ),
        "kitFinish" to mapOf("result" to "「自动判定」会在有未完成任务时发出提醒"),
        "findImage" to mapOf("var" to "找到的位置存到哪个变量", "path" to "模板图片在手机里的路径", "th" to "相似度阈值（0~1，越高越严格）"),
        "ocrSelect" to mapOf("engine" to "文字识别引擎，不知道选哪个就用「自动选择」", "var" to "识别出的文字存到哪个变量"),
        "findColor" to mapOf("var" to "找到的坐标存到哪个变量", "color" to "十六进制颜色值，如 #FF3B30", "th" to "颜色容差（0~255，越大越宽松）"),
        "findMultiColors" to mapOf("var" to "命中坐标存到哪个变量", "firstColor" to "第一个基准点颜色", "offsets" to "相对偏移点和颜色列表", "th" to "颜色容差（0~255）"),
        "yoloDetect" to mapOf("modelDir" to "手机里存放模型文件的文件夹路径", "var" to "检测结果存到哪个变量", "conf" to "最低置信度（0~1，越低越容易检出但可能误检）"),
        "saveScreen" to mapOf("path" to "截图保存的文件路径"),
        "filesWrite" to mapOf("path" to "要写入的文件路径", "content" to "写入的内容", "append" to "勾选表示接在原文件末尾，不勾选会覆盖原文件"),
        "filesRead" to mapOf("var" to "读出的内容存到哪个变量", "path" to "要读取的文件路径"),
        "storagePut" to mapOf("key" to "数据名字（键）", "value" to "要保存的值"),
        "storageGet" to mapOf("key" to "要读取的数据名字（键）", "var" to "读出来存到哪个变量"),
        "assertBlock" to mapOf("cond" to "必须成立的条件，不成立就报错停下", "msg" to "条件不成立时显示的提示")
    )
}