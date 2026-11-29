package com.autojs6.studio.platform

/** Desktop and Android both sit on the JVM, so one actual covers both source sets. */
actual fun nowMillis(): Long = System.currentTimeMillis()
