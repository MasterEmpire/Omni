# Main Activity & Activities
-keep class com.omni.hub.MainActivity { *; }
-keep class com.omni.hub.container.PluginContainerActivity { *; }
-keep class com.omni.hub.services.OmniKeyboardService { *; }

# Shared API Contracts (Crucial for Dynamic Code Execution)
-keep class com.omni.hub.api.** { *; }
-keep interface com.omni.hub.api.** { *; }
-keep class com.omni.hub.loader.** { *; }
-keep class com.omni.hub.services.** { *; }

# Kotlin Standard Library & Coroutines
-keep class kotlin.** { *; }
-keep class kotlinx.** { *; }

# Jetpack Compose Internals
-keep class androidx.compose.** { *; }
-keep class androidx.activity.compose.** { *; }
-keep class androidx.lifecycle.** { *; }
-keep class androidx.savedstate.** { *; }
-dontwarn com.google.errorprone.annotations.**

# Networking
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**

# WebKit & Multi-Profile Support
-keep class androidx.webkit.** { *; }
-dontwarn androidx.webkit.**

# WebKit Javascript Interface Bridge & Reflection
-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.omni.plugin.browser.OmniBlobBridge { *; }
-keep class com.omni.plugin.browser.models.OmniClipboardBridge { *; }

# Reorderable Library
-keep class sh.calvin.reorderable.** { *; }
-dontwarn sh.calvin.reorderable.**

# AndroidX Media3 (ExoPlayer)
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**
# NewPipeExtractor + Rhino JS Engine
-keep class org.schabi.newpipe.** { *; }
-dontwarn org.schabi.newpipe.**
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.tools.**
-dontwarn javax.annotation.**