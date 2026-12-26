package com.autojs6.studio.ui.palette

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autojs6.studio.catalog.Catalog
import com.autojs6.studio.platform.Platform
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val PATH = "a6studio.palette.v1"
private const val RECENT_LIMIT = 12

@Serializable
private data class SavedPalette(val favorites: List<String> = emptyList(), val recent: List<String> = emptyList())

/** 仅保存积木类型，跨项目复用，不存搜索词、脚本内容和参数。 */
internal class PalettePreferences(private val platform: Platform) {
    private var data by mutableStateOf(read())
    val favorites get() = data.favorites
    val recent get() = data.recent

    private fun read(): SavedPalette {
        val saved = runCatching {
            Json.decodeFromString<SavedPalette>(platform.readTextFile(PATH) ?: return SavedPalette())
        }.getOrNull() ?: return SavedPalette()
        fun valid(types: List<String>) = types.distinct().filter { Catalog.byType(it) != null }
        return SavedPalette(valid(saved.favorites), valid(saved.recent).take(RECENT_LIMIT))
    }

    private fun update(next: SavedPalette): Boolean {
        if (next == data) return true
        data = next
        return runCatching { platform.writeTextFile(PATH, Json.encodeToString(next)) }.getOrDefault(false)
    }

    fun toggle(type: String): Boolean {
        if (Catalog.byType(type) == null) return false
        return update(data.copy(favorites = if (type in favorites) favorites - type else favorites + type))
    }

    fun used(type: String) {
        if (Catalog.byType(type) == null || recent.firstOrNull() == type) return
        update(data.copy(recent = (listOf(type) + (recent - type)).take(RECENT_LIMIT)))
    }
}
