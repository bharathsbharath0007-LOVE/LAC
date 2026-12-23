# Keep line numbers and source file attribute for Crashlytics symbolication
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# Preserve @Keep annotated models and data classes serialized with Firestore
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep <fields>;
    @androidx.annotation.Keep <methods>;
}
-keep class com.example.data.** { *; }
-keep class com.example.firebase.** { *; }
-keep class com.example.notifications.MitrFirebaseMessagingService { *; }

# Firebase & Google Play Services
-dontwarn com.google.firebase.**
-keep class com.google.firebase.firestore.** { *; }
-keep class com.google.firebase.functions.** { *; }
-keep class com.google.firebase.ai.** { *; }
-keep class com.google.firebase.appcheck.** { *; }
-keep class com.google.firebase.crashlytics.** { *; }
-keep class com.google.firebase.perf.** { *; }
-dontwarn com.google.android.gms.**

# OkHttp / Kotlin Coroutines
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}

# Razorpay Android Checkout (used strictly for worker wage payments in WagePaymentRepository)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.razorpay.** { *; }
-dontwarn com.razorpay.**
-keepclasseswithmembers class * {
    public void onPayment*(...);
}
