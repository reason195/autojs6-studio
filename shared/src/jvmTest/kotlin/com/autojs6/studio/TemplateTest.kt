package com.autojs6.studio

import com.autojs6.studio.catalog.CodeGen
import com.autojs6.studio.catalog.Friendly
import com.autojs6.studio.model.Templates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TemplateTest {

    @Test
    fun `built-in templates are empty in favor of official AutoJs6 samples`() {
        assertTrue(Templates.all.isEmpty())
    }

    @Test
    fun `friendliness covers every category and every starter block`() {
        val catIds = com.autojs6.studio.catalog.Catalog.CATS.map { it.id }
        assertEquals(catIds.toSet(), Friendly.categories.map { it.id }.toSet(), "category list drifted")
        Friendly.starterBlocks.forEach { type ->
            assertTrue(
                com.autojs6.studio.catalog.Catalog.byType(type) != null,
                "starter block $type does not exist"
            )
            assertTrue(Friendly.describe(type).isNotEmpty(), "starter block $type has no description")
        }
    }

    @Test
    fun `every block has a plain language description`() {
        val missing = com.autojs6.studio.catalog.Catalog.all()
            .map { it.type }
            .filter { Friendly.describe(it).isEmpty() }
        assertEquals(emptyList(), missing, "blocks without a beginner description")
    }
}
