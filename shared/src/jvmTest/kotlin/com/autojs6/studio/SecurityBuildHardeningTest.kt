package com.autojs6.studio

import com.autojs6.studio.config.StudioAppIds
import com.autojs6.studio.config.VersionCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 第八轮审查（2026-12-10）：安全 / 构建。
 *
 * 一是 Studio 自身包名收敛到 [StudioAppIds]（debug 版带 `.debug` 后缀，历史 10 处字面量比较会漏判）；
 * 二是 versionCode 由版本号唯一推导，且非法版本号必须当场失败而不是悄悄回退。
 */
class SecurityBuildHardeningTest {

    @Test
    fun studioAppIdsCoverBothReleaseAndDebug() {
        assertEquals("com.autojs6.studio", StudioAppIds.RELEASE)
        assertEquals("com.autojs6.studio.debug", StudioAppIds.DEBUG)
        assertEquals(setOf(StudioAppIds.RELEASE, StudioAppIds.DEBUG), StudioAppIds.ALL)
    }

    @Test
    fun debugPackageIsRecognizedAsStudioItself() {
        assertTrue(StudioAppIds.isStudio("com.autojs6.studio.debug"), "debug 版也是 Studio 自己")
        assertTrue(StudioAppIds.isStudio("com.autojs6.studio"), "正式版是 Studio 自己")
    }

    @Test
    fun otherPackagesAreNotStudio() {
        for (pkg in listOf("", "com.android.systemui", "com.autojs6.studio2", "com.autojs6.studio.debug.x")) {
            assertFalse(StudioAppIds.isStudio(pkg), "不应把「$pkg」当成 Studio 自己")
        }
    }

    @Test
    fun versionCodeDerivationIsMonotonic() {
        // 1.0.0 < 1.0.1 < 1.1.0 < 2.0.0，且互不撞号
        val codes = listOf("1.0.0", "1.0.1", "1.1.0", "2.0.0").map { VersionCode.of(it) }
        assertEquals(codes.sorted(), codes, "versionCode 必须随版本号单调递增")
        assertEquals(codes.toSet().size, codes.size, "不同版本不能撞到同一个 versionCode")
    }

    @Test
    fun versionCodeMatchesDocumentedFormula() {
        assertEquals(10007, VersionCode.of("1.0.7"), "口径变更后 1.0.7 应为 10007（远大于历史最大值 8）")
    }

    @Test
    fun versionCodeDerivationRejectsMalformedVersions() {
        for (bad in listOf("1.0", "1.0.x", "", "1.2.3.4", "100.0.0")) {
            assertFailsWith<IllegalArgumentException>("「$bad」应被拒绝而不是回退") {
                VersionCode.of(bad)
            }
        }
    }
}
