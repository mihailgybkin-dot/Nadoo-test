# Capacitor / WebView bridges — keep JS interface entry points
-keep class com.getcapacitor.** { *; }
-keep class com.capacitorjs.** { *; }
-keepclassmembers class * {
    @com.getcapacitor.PluginMethod *;
}

# Cordova plugins (if any)
-keep class org.apache.cordova.** { *; }
-keep class * extends org.apache.cordova.CordovaPlugin { *; }

# Keep line numbers for crash reports; hide original source file names
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# AndroidX / annotations used by Capacitor
-dontwarn com.getcapacitor.**
-dontwarn org.apache.cordova.**
-keep class ru.rustore.sdk.** { *; }
-dontwarn ru.rustore.sdk.**
