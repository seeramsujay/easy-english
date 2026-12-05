# kotlinx.serialization: keep generated serializers for @Serializable classes (navigation routes, JSON models).
-keepattributes *Annotation*, InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class com.easyenglish.app.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.easyenglish.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
# Tink references optional annotation-only dependencies.
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
