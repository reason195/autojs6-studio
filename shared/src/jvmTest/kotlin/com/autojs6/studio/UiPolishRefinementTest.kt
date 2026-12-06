package com.autojs6.studio

import androidx.compose.ui.unit.dp
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.catalog.Friendly
import com.autojs6.studio.ui.AndroidColors
import com.autojs6.studio.ui.AndroidStyle
import com.autojs6.studio.ui.DesktopColors
import com.autojs6.studio.ui.DesktopStyle
import com.autojs6.studio.ui.Palette
import com.autojs6.studio.ui.components.BadgeKind
import com.autojs6.studio.ui.components.badgeKindOf
import com.autojs6.studio.ui.panes.toolGroupLabel
import com.autojs6.studio.ui.panes.toolGroupOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UiPolishRefinementTest {

    @Test
    fun `studio styles define distinct desktop and android corner radii`() {
        assertEquals(12.dp, DesktopStyle.shapeLg)
        assertEquals(8.dp, DesktopStyle.shapeSm)
        assertEquals(16.dp, AndroidStyle.shapeLg)
        assertEquals(10.dp, AndroidStyle.shapeSm)
        assertTrue(DesktopStyle.canvasDots)
        assertTrue(!AndroidStyle.canvasDots)
    }

    @Test
    fun `palette applyStyle switches active colors cleanly`() {
        try {
            Palette.applyStyle(AndroidStyle)
            assertEquals(AndroidColors.bg, Palette.bg)
            assertEquals(AndroidColors.accent, Palette.accent)

            Palette.applyStyle(DesktopStyle)
            assertEquals(DesktopColors.bg, Palette.bg)
            assertEquals(DesktopColors.panel, Palette.panel)
        } finally {
            Palette.applyStyle(DesktopStyle)
        }
    }

    @Test
    fun `badgeKindOf maps all status levels with idle fallback`() {
        assertEquals(BadgeKind.OK, badgeKindOf("ok"))
        assertEquals(BadgeKind.WARN, badgeKindOf("warn"))
        assertEquals(BadgeKind.ERR, badgeKindOf("err"))
        assertEquals(BadgeKind.RUN, badgeKindOf("run"))
        assertEquals(BadgeKind.IDLE, badgeKindOf(""))
        assertEquals(BadgeKind.IDLE, badgeKindOf("unknown"))
    }

    @Test
    fun `palette first category is non-empty for initial expanded state`() {
        assertTrue(Catalog.CATS.isNotEmpty(), "Catalog.CATS should not be empty")
        val firstCat = Catalog.CATS.first()
        val firstBlocks = Catalog.byCat(firstCat.id)
        assertTrue(firstBlocks.isNotEmpty(), "First category '${firstCat.id}' should contain blocks")

        val beginnerStarterInFirst = firstBlocks.filter {
            it.type in Friendly.starterBlocks && Friendly.isBeginnerCategory(it.cat)
        }
        assertTrue(
            beginnerStarterInFirst.isNotEmpty(),
            "First category '${firstCat.id}' should contain starter blocks for beginner mode"
        )
    }

    @Test
    fun `toolGroupOf and toolGroupLabel cover autojs and proxypin verbs`() {
        assertEquals("ui", toolGroupOf("ui_dump"))
        assertEquals("UI / 无障碍", toolGroupLabel("ui"))
        assertEquals("list", toolGroupOf("list_flows"))
        assertEquals("列表", toolGroupLabel("list"))
        assertNull(toolGroupOf("singleword"))
        assertEquals("custom", toolGroupLabel("custom"))
    }
}
