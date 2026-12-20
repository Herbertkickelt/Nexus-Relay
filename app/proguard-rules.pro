# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Keep WebView JavaScript bridge methods and annotations
-keepattributes JavascriptInterface,RuntimeVisibleAnnotations,Signature
-keepclassmembers class com.example.web.NexusJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep Moshi Kotlin / codegen classes
-keepclassmembers class * {
    @com.squareup.moshi.FromJson <methods>;
    @com.squareup.moshi.ToJson <methods>;
}
-keep @com.squareup.moshi.JsonClass class * { *; }

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
