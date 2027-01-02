import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
}

// 版本号与 versionCode 的唯一口径。gradle.properties 的版本号同时供桌面 packageVersion 与
// Android versionName 使用；versionCode 由它推导（major * 10000 + minor * 100 + patch），不再手改。
// shared 的 config/VersionCode.kt 是同一口径的可单测实现，tools/audit.py 会核对两处公式与版本号格式。
val appVersion = providers.gradleProperty("a6studio.version").get()

fun versionCodeOf(version: String): Int {
    val parts = version.trim().split(".")
    require(parts.size == 3) {
        "版本号必须形如 x.y.z（gradle.properties 的 a6studio.version）：\"$version\""
    }
    val major = parts[0].toIntOrNull()
    val minor = parts[1].toIntOrNull()
    val patch = parts[2].toIntOrNull()
    require(major != null && minor != null && patch != null) { "版本号各段必须是数字：\"$version\"" }
    require(major in 0..99 && minor in 0..99 && patch in 0..99) { "版本号每段必须在 0..99：\"$version\"" }
    return major * 10000 + minor * 100 + patch
}

// ---- 正式版(release)签名 ----
// 从仓库根目录的 keystore.properties 读取（已被 .gitignore 忽略，绝不入库）。
// 文件不存在时：release 构建仍可编译，但不签名（避免 CI 上没有私钥时直接失败）。
// 换成自己的正式 key 时只改 keystore.properties 即可，无需改本文件。
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}

android {
    namespace = "com.autojs6.studio.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.autojs6.studio"
        minSdk = 26
        targetSdk = 35
        // versionCode 由 versionName 推导（口径固定），两者不会再对不上。
        versionCode = versionCodeOf(appVersion)
        versionName = appVersion
        // 悬浮条服务生命周期用 instrumentation 测试锁住（权限授予/撤销、addView 失败）。
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // 固定的 debug 签名。默认的 ~/.android/debug.keystore 每台机器、每个 CI runner 都是新生成的，
    // 于是同一个版本号的 APK 签名各不相同：装过上一版的人无法覆盖升级（INSTALL_FAILED_UPDATE_
    // INCOMPATIBLE），每跑一次 CI 就要先卸载。这里放一把公开的、只用于 debug 的密钥，本地与 CI
    // 签出来的包才能互换升级。**它不是发布密钥**，正式上架必须换成自己的 release key。
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("tools/debug.keystore")
            storePassword = "a6studio"
            keyAlias = "a6studio"
            keyPassword = "a6studio"
        }
        create("release") {
            // 正式版密钥：只有 keystore.properties 存在时才配置（私钥不入库）
            if (keystorePropsFile.exists()) {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildFeatures { compose = true }

    buildTypes {
        debug {
            // 不区分 debug/release：两者共用 applicationId com.autojs6.studio，共享同一份私有数据。
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 有正式版密钥就签名，打出可直接上架/分发且能覆盖升级的 release 包
            if (keystorePropsFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    // CI 跑 `:androidApp:lintDebug`：只有 error 级别挡住构建，存量 warning 留在报告里慢慢清
    // （一次性清零不现实，但 NewApi / 权限 / manifest 这类真错必须挡住）。
    // 不查依赖模块：shared 的 lint 会被 app 的 lint 任务一并分析，重复报没有意义。
    lint {
        abortOnError = true
        warningsAsErrors = false
        checkDependencies = false
        // 报告文件名固定，CI 失败时直接收 html + xml
        htmlReport = true
        xmlReport = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":shared"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    // `by viewModels()`：状态放进 ViewModel，旋转屏幕不再重建 StudioState
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.ktor.client.okhttp)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
