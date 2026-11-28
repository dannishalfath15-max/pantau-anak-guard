# Pertahankan seluruh data class model Firestore agar deserialisasi tetap akurat
-keep class id.pantauanak.guard.data.model.** { *; }
-keepattributes Signature, InnerClasses, EnclosingMethod

# Pertahankan nama field Kotlin Coroutines & Firebase
-keepclassmembers class * {
    @com.google.firebase.firestore.PropertyName <fields>;
    @com.google.firebase.firestore.PropertyName <methods>;
}
-dontwarn com.google.errorprone.annotations.**
