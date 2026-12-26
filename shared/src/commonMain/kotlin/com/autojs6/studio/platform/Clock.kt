package com.autojs6.studio.platform

/**
 * Current wall-clock time in milliseconds since the epoch.
 *
 * `commonMain` used to call `System.currentTimeMillis()` directly, which only works because the
 * project currently targets the JVM (desktop) and Android. Going through this expect declaration
 * keeps the shared code buildable on any future target (iOS, web, native).
 */
expect fun nowMillis(): Long


/** Local wall-clock parts used in generated-file banners. */
data class LocalTimeParts(
    val year: Int,
    val month: Int,
    val day: Int,
    val hour: Int,
    val minute: Int
)

expect fun nowLocal(): LocalTimeParts

/** Thread-safe monotonically increasing sequence for collision-free IDs. */
expect fun nextUniqueSeq(): Long
