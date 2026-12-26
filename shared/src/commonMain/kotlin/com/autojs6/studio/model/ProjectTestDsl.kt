package com.autojs6.studio.model

import kotlinx.serialization.Serializable

/**
 * 本地可执行测试 DSL（P3）。
 *
 * 测试草案只描述「场景 + 断言」，由 [com.autojs6.studio.ai.AiTestEngineer] 在本地
 * 对工程模型、静态诊断和生成代码语法做确定性求值；模型生成的内容本身永远不会被当成通过结果。
 */
@Serializable
data class ProjectTestSuite(
    val name: String = "本地测试套件",
    val cases: List<ProjectTestCase> = emptyList()
)

@Serializable
data class ProjectTestCase(
    val id: String,
    val name: String,
    val requirement: String = "",
    /** 前置条件（人类可读，不参与求值）。 */
    val preconditions: List<String> = emptyList(),
    /** 场景动作；引用到的 blockId/blockType 会计入覆盖映射。 */
    val actions: List<TestAction> = emptyList(),
    /** 本地可执行断言，必须至少一条；真实结果只看这里的求值。 */
    val assertions: List<TestAssertion> = emptyList(),
    /** 清理步骤（人类可读，不参与求值）。 */
    val cleanup: List<String> = emptyList(),
    /** 用例聚焦的积木 ID，用于覆盖映射。 */
    val targetBlockIds: List<String> = emptyList()
)

@Serializable
data class TestAction(
    val kind: String = "manual",
    val blockId: String = "",
    val blockType: String = "",
    val note: String = ""
)

/**
 * 单条可执行断言。kind 必须是 [com.autojs6.studio.ai.ALLOWED_TEST_ASSERTION_KINDS] 之一，
 * 未知 kind 会被结构校验直接拒绝，避免「模型自评」混进执行结果。
 */
@Serializable
data class TestAssertion(
    val kind: String,
    val blockId: String = "",
    val blockType: String = "",
    val paramKey: String = "",
    val expected: String = "",
    val message: String = ""
)
