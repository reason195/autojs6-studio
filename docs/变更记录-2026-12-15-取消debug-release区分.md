# 变更记录 · 2026-12-15 · 取消 debug/release 区分

按用户决定，取消 debug 与 release 的区分。

## 改动

- `androidApp/build.gradle.kts`：删除 debug buildType 的 `applicationIdSuffix = ".debug"`。
  debug 与 release 同为 `com.autojs6.studio`，不再有独立私有目录，共享同一份数据/令牌。
- `shared/src/commonMain/kotlin/com/autojs6/studio/config/StudioAppIds.kt`：删除 `DEBUG` 常量，
  `ALL = setOf(RELEASE)`，`isStudio` 只认 `com.autojs6.studio`；注释同步。
- `shared/src/jvmTest/kotlin/com/autojs6/studio/SecurityBuildHardeningTest.kt`：改为单包名断言
  （`studioAppIdIsSingleSource` / `studioAppIdIsStudioItselfAndHasNoDebugVariant`）。
- `README.md`：删除 `.debug` 后缀 / 数据隔离 / 首次重新导入的说明。
- `tools/audit.py`：`studio-package` 提示文案去掉 debug 后缀说法。
- `shared/src/commonMain/kotlin/com/autojs6/studio/ui/StudioStateDevice.kt`：注释去掉 debug 首次安装措辞。
- `docs/全面审查与优化-第八轮-2026-12-10.md` 中第八轮 #1 的 debug 包隔离属历史记录，原文保留。

## 验证

- `python3 tools/audit.py` → 0 error / 0 warn / 0 info
- `python3 -m unittest discover -s tools -p 'test_*.py'` → 16 tests OK
- `sh gradlew --offline :shared:jvmTest` → 462 tests / 0 failed / 0 errors / 0 skipped
- `sh gradlew --offline :desktop:compileKotlinJvm` → BUILD SUCCESSFUL
- `sh gradlew --offline :androidApp:assembleDebug` → BUILD SUCCESSFUL；apkanalyzer 读 APK：application-id=`com.autojs6.studio`（无 `.debug` 后缀）、version-name=1.0.7
- `git diff --check` → 通过
