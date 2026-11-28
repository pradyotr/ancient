# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keep,includedescriptorclasses class com.pradyot.ancient.**$$serializer { *; }
-keepclassmembers class com.pradyot.ancient.** {
    *** Companion;
}
-keepclasseswithmembers class com.pradyot.ancient.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
