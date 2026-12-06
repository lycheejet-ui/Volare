# Volare ProGuard / R8 rules
-optimizations !class/merging/*

-keep class com.kingzcheung.xime.util.** { *; }
-keep class kotlin.Metadata { *; }

-keep class com.kingzcheung.xime.rime.** { *; }
-keep class com.kingzcheung.xime.**Jni** { *; }

# Keep kotlinx.serialization models & generated serializers for personalization/archive/touch/ai
-keep @kotlinx.serialization.Serializable class com.kingzcheung.xime.** { *; }
-keepclassmembers class com.kingzcheung.xime.** {
    *** Companion;
}
-keepclasseswithmembers class com.kingzcheung.xime.**$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}

-keepattributes SourceFile,LineNumberTable

-dontwarn javax.script.**
-dontwarn org.apache.bcel.**
-dontwarn com.sun.nio.file.**
-dontwarn kotlin.Cloneable$DefaultImpls
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
