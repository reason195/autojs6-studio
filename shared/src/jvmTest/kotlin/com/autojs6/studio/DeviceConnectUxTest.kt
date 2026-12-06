package com.autojs6.studio

import com.autojs6.studio.bridge.DeviceInfo
import com.autojs6.studio.bridge.DevicePluginStatus
import com.autojs6.studio.bridge.DeviceScriptEntry
import com.autojs6.studio.ui.panes.DeviceScriptScopeFilter
import com.autojs6.studio.ui.panes.buildDeviceConnectSummary
import com.autojs6.studio.ui.panes.countDeviceScriptScopes
import com.autojs6.studio.ui.panes.devicePluginLabel
import com.autojs6.studio.ui.panes.filterDeviceScriptsForDialog
import com.autojs6.studio.ui.panes.formatScriptSize
import com.autojs6.studio.ui.panes.scriptDirectoryLabel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeviceConnectUxTest {

    private val sampleScripts = listOf(
        DeviceScriptEntry(name = "main.js", path = "main.js", size = 512L),
        DeviceScriptEntry(name = "jd_checkin.js", path = "jd_checkin.js", size = 2048L),
        DeviceScriptEntry(name = "daily.js", path = "tasks/daily.js", size = 1536L),
        DeviceScriptEntry(name = "helper.js", path = "lib/net/helper.js", size = 1_572_864L)
    )

    @Test
    fun `countDeviceScriptScopes counts total root and subdir entries`() {
        val counts = countDeviceScriptScopes(sampleScripts)
        assertEquals(4, counts.total)
        assertEquals(2, counts.root)
        assertEquals(2, counts.subdir)

        val empty = countDeviceScriptScopes(emptyList())
        assertEquals(0, empty.total)
        assertEquals(0, empty.root)
        assertEquals(0, empty.subdir)
    }

    @Test
    fun `filterDeviceScriptsForDialog filters by scope and case-insensitive query`() {
        val all = filterDeviceScriptsForDialog(sampleScripts, "", DeviceScriptScopeFilter.ALL)
        assertEquals(4, all.size)

        val rootOnly = filterDeviceScriptsForDialog(sampleScripts, "", DeviceScriptScopeFilter.ROOT)
        assertEquals(listOf("main.js", "jd_checkin.js"), rootOnly.map { it.path })

        val subdirOnly = filterDeviceScriptsForDialog(sampleScripts, "", DeviceScriptScopeFilter.SUBDIR)
        assertEquals(listOf("tasks/daily.js", "lib/net/helper.js"), subdirOnly.map { it.path })

        val byName = filterDeviceScriptsForDialog(sampleScripts, "CHECKIN", DeviceScriptScopeFilter.ALL)
        assertEquals(listOf("jd_checkin.js"), byName.map { it.path })

        val byPath = filterDeviceScriptsForDialog(sampleScripts, "lib/net", DeviceScriptScopeFilter.SUBDIR)
        assertEquals(listOf("lib/net/helper.js"), byPath.map { it.path })

        val mismatch = filterDeviceScriptsForDialog(sampleScripts, "tasks", DeviceScriptScopeFilter.ROOT)
        assertTrue(mismatch.isEmpty())
    }

    @Test
    fun `scriptDirectoryLabel distinguishes root and nested subdirectories`() {
        assertEquals("根目录", scriptDirectoryLabel("main.js"))
        assertEquals("tasks", scriptDirectoryLabel("tasks/daily.js"))
        assertEquals("lib/net", scriptDirectoryLabel("lib/net/helper.js"))
    }

    @Test
    fun `formatScriptSize formats bytes kilobytes and megabytes cleanly`() {
        assertEquals("", formatScriptSize(0L))
        assertEquals("", formatScriptSize(-5L))
        assertEquals("512 B", formatScriptSize(512L))
        assertEquals("1.5 KB", formatScriptSize(1536L))
        assertEquals("2.0 KB", formatScriptSize(2048L))
        assertEquals("1.5 MB", formatScriptSize(1_572_864L))
    }

    @Test
    fun `buildDeviceConnectSummary produces compact headline and subline with plugin counts`() {
        val info = DeviceInfo(
            manufacturer = "Xiaomi",
            model = "23049RAD8C",
            androidRelease = "14",
            androidApi = "34",
            versionName = "6.8.0",
            versionCode = "680",
            accessibilityReady = true,
            batteryPercent = "85",
            plugins = listOf(
                DevicePluginStatus(id = "ocr", name = "OCR", available = true),
                DevicePluginStatus(id = "opencv", name = "OpenCV", available = true),
                DevicePluginStatus(id = "yolo", name = "YOLO", available = false)
            )
        )
        val summary = buildDeviceConnectSummary(info)
        assertEquals("Xiaomi 23049RAD8C · Android 14 · 电量 85%", summary.headline)
        assertEquals("无障碍 ✓ · AutoJs6 6.8.0 · 插件 2/3", summary.subline)
        assertEquals(2, summary.installedPlugins)
        assertEquals(3, summary.totalPlugins)
    }

    @Test
    fun `buildDeviceConnectSummary flags missing accessibility and handles sparse fields`() {
        val info = DeviceInfo(accessibilityReady = false)
        val summary = buildDeviceConnectSummary(info)
        assertEquals("未知设备", summary.headline)
        assertEquals("无障碍未开启", summary.subline)
        assertEquals(0, summary.installedPlugins)
        assertEquals(0, summary.totalPlugins)
    }

    @Test
    fun `devicePluginLabel maps known plugin ids and preserves unknown ids`() {
        assertEquals("OCR", devicePluginLabel("ocr"))
        assertEquals("离线文档", devicePluginLabel("docs"))
        assertEquals("条码", devicePluginLabel("barcode"))
        assertEquals("custom-plugin", devicePluginLabel("custom-plugin"))
    }
}
