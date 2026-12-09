# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile
# --- Native inference libraries ---------------------------------------------------------------
# sherpa-onnx and llama-android ship no consumer rules, and their JNI code looks up Java classes,
# fields and constructors by name (config objects, results, callbacks). Keep them intact.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class dev.ffmpegkit.llama.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
