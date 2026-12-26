package com.autojs6.studio.platform

/** Desktop and Android both sit on the JVM, so one actual covers both source sets. */
actual fun nowMillis(): Long = System.currentTimeMillis()


actual fun nowLocal(): LocalTimeParts {
    val now = java.time.LocalDateTime.now()
    return LocalTimeParts(now.year, now.monthValue, now.dayOfMonth, now.hour, now.minute)
}

private val uniqueSeq = java.util.concurrent.atomic.AtomicLong(0L)

actual fun nextUniqueSeq(): Long = uniqueSeq.incrementAndGet()
