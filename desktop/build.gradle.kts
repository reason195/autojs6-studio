import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvm()
    sourceSets {
        jvmMain.dependencies {
            implementation(project(":shared"))
            implementation(compose.desktop.currentOs)
            // ktor-client-cio 由 :shared 的 jvmMain 提供（Main.kt 直接用 CIO 时需要 api 传递）。
            implementation(libs.ktor.client.cio)
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.autojs6.studio.desktop.MainKt"

        // The Compose plugin already writes -Dskiko.library.path, the resources dir and the
        // swing globals into the packaged .cfg. Listing them here again only duplicated them,
        // and the resources dir ended up mangled into `$APPDIR` + `esources` (a stray `\r`).
        // Keep just the heap size.
        jvmArgs += listOf("-Xmx2048m")

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb)
            // jlink 只打进显式列出的 JDK 模块；漏掉的模块在 IDE 里正常、MSI 里会 NoClassDefFoundError（N-M10）。
            // 新增依赖后请用 `./gradlew :desktop:suggestRuntimeModules` 核对后补进这里。
            modules("java.instrument", "java.management", "jdk.dynalink", "jdk.unsupported")
            packageName = "AutoJs6 Studio"
            // jpackage 与版本号的关系：MSI 文件名和升级判断都来自这里，必须与 Android 一致地取自
            // gradle.properties，否则两处手改迟早对不上。
            packageVersion = providers.gradleProperty("a6studio.version").get()
            // ASCII only: jpackage puts this into the MSI summary info, and WiX 3.x then fails
            // with a bare `light.exe ... exited with 311 code` if the text is not Latin
            // (verified on JDK 21 + WiX 3.11: Chinese description fails, ASCII succeeds).
            // The Chinese product description lives in the app UI and the release notes.
            description = "AutoJs6 visual scripting studio"
            // Shown in the MSI/apps list; jpackage prints "Unknown" otherwise.
            vendor = "reason195"
            copyright = "MPL-2.0"

            windows {
                // Stable GUIDs so an upgrade replaces the previous install instead of stacking.
                upgradeUuid = "7B690782-9016-39CF-9852-3AD1D1EEAFB8"
                menuGroup = "AutoJs6 Studio"
                shortcut = true
                dirChooser = true
                // 不要打开 perUserInstall：按用户安装虽然不需要管理员权限，但 Windows Installer 在非提权的
                // 按用户安装里同样会发现按机器安装的旧版（MsiEnumRelatedProducts 不分上下文），随后
                // RemoveExistingProducts 去卸载它却拿不到管理员权限——装过旧版的电脑上安装会中途失败。
                // 没有管理员权限的用户请用免安装的 zip。
            }
        }
    }
}

// 版本号写进 jar 的 manifest（Implementation-Version），应用内的「检查更新」据此和 GitHub 最新发布比较。
// 仍然只有 gradle.properties 的 a6studio.version 这一个来源。
tasks.named<Jar>("jvmJar") {
    manifest {
        attributes("Implementation-Version" to providers.gradleProperty("a6studio.version").get())
    }
}
