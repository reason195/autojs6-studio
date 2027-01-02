# AutoJs6 Studio Android Release R8 / ProGuard 规则
# 原则：只保留反序列化、Rhino 语法解析器、Ktor/OkHttp 反射入口与 Android 组件。

# kotlinx.serialization 生成的序列化器与伴生对象
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.autojs6.studio.**$$serializer { *; }
-keepclassmembers class com.autojs6.studio.** {
    *** Companion;
}
-keepclasseswithmembers class com.autojs6.studio.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Rhino 1.9.2（仅用于 JsAstImporter / ScriptLint 的语法解析）
-keep class org.mozilla.javascript.Parser { *; }
-keep class org.mozilla.javascript.CompilerEnvirons { *; }
-keep class org.mozilla.javascript.ErrorReporter { *; }
-keep class org.mozilla.javascript.ast.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-dontwarn javax.script.**
-dontwarn java.lang.invoke.**

# Ktor / OkHttp / Coroutines 反射入口
-dontwarn io.ktor.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn org.slf4j.**
-keepclassmembers class kotlinx.coroutines.android.AndroidDispatcherFactory { *; }
-keepclassmembers class kotlinx.coroutines.android.AndroidExceptionPreHandler { *; }

# Android 宿主组件与 ViewModel
-keep class com.autojs6.studio.android.MainActivity { *; }
-keep class com.autojs6.studio.android.StudioViewModel { *; }
-keep class com.autojs6.studio.android.KeepAliveService { *; }
-keep class com.autojs6.studio.android.FloatingControlService { *; }
