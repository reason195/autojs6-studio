package com.autojs6.studio.model

/**
 * Built-in templates have been removed in favor of official AutoJs6 samples
 * loaded directly from the connected device (`autojs6://samples/`).
 */
data class Template(
    val id: String,
    val title: String,
    val summary: String,
    val build: () -> Project
)

object Templates {
    val all: List<Template> = emptyList()

    fun byId(id: String): Template? = all.firstOrNull { it.id == id }
}
