import java.math.BigInteger
import java.security.MessageDigest
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    androidTarget {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm()

    sourceSets {
        // Shared JVM/Android source set (e.g. Rhino AST parser in JsAstImporter, AtomicFiles, DNS check).
        val commonMain by getting
        val jvmAndroidMain by creating { dependsOn(commonMain) }
        val androidMain by getting { dependsOn(jvmAndroidMain) }
        val jvmMain by getting { dependsOn(jvmAndroidMain) }

        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            // api: the platform hosts wire in an HttpClient engine themselves.
            api(libs.ktor.client.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmAndroidMain.dependencies {
            implementation(libs.rhino)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.cio)
            implementation(libs.kotlinx.coroutines.swing)
            // Windows DPAPI（桌面端令牌密钥），JDK 没有对应接口。
            implementation(libs.jna.platform)
            implementation(compose.desktop.currentOs)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.androidx.activity.compose)
        }
    }
}

/** 令牌的 SHA-256 摘要（小写十六进制）。空值保持空串，避免把「没设令牌」当成一个哈希。 */
fun sha256Hex(value: String): String =
    if (value.isEmpty()) "" else
        BigInteger(1, MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))
            .toString(16).padStart(64, '0')

// LiveMcpTest 靠环境变量连真机。Gradle 默认不把环境变量当输入，换一台手机（或换令牌）后
// 任务仍是 UP-TO-DATE，跑的还是上一台的日志——实测踩过。声明成输入后每次都会真的重跑。
tasks.withType<Test>().configureEach {
    val mcpUrl = providers.environmentVariable("A6_MCP_URL").orElse("")
    val mcpToken = providers.environmentVariable("A6_MCP_TOKEN").orElse("")
    // URL 不是凭据（只是内网地址），保持明文输入：一眼能看出这次是为哪台设备重跑。
    inputs.property("A6_MCP_URL", mcpUrl)
    // 令牌是凭据：输入快照里只放 SHA-256。换令牌 → 摘要变 → 任务重跑（保留原语义）；
    // 而 .gradle 任务历史与构建缓存里只有哈希，拿不到可用的明文令牌。
    inputs.property("A6_MCP_TOKEN_SHA256", mcpToken.map { sha256Hex(it) })
    // 令牌本身只经环境变量交给测试进程（LiveMcpTest 从 System.getenv 读取），不进 inputs 快照。
    environment("A6_MCP_TOKEN", mcpToken.get())

    // USB 直连的端到端（LiveMcpTest 里真的跑 adb）默认跳过；插着手机时设 A6_USB_LIVE=1 才跑。
    val usbLive = providers.environmentVariable("A6_USB_LIVE").orElse("")
    inputs.property("A6_USB_LIVE", usbLive)
    environment("A6_USB_LIVE", usbLive.get())
}

android {
    namespace = "com.autojs6.studio.shared"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
