# Nokt Pro Camera - R8 / ProGuard Rules

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.nokt.camera.licensing.**$$serializer { *; }
-keepclassmembers class com.nokt.camera.licensing.** {
    *** Companion;
}
-keepclasseswithmembers class com.nokt.camera.licensing.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.nokt.camera.storage.**$$serializer { *; }
-keepclassmembers class com.nokt.camera.storage.** {
    *** Companion;
}
-keepclasseswithmembers class com.nokt.camera.storage.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Ktor + OkHttp
-dontwarn io.ktor.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.slf4j.**
-keep class io.ktor.** { *; }

# Google Tink (Android Keystore AEAD)
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**
-dontwarn javax.annotation.**

# AndroidX DataStore
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}

# AndroidX ExifInterface
-keep class androidx.exifinterface.media.ExifInterface { *; }

# Keep native OpenGL ES callbacks & Camera2 classes
-keepclassmembers class com.nokt.camera.gl.** { *; }
-keepclassmembers class com.nokt.camera.camera.** { *; }

# Google ML Kit (Bundled Selfie Segmentation & Barcode Scanning)
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
