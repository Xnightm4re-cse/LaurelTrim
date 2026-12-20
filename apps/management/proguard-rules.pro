# Laurel & Trim Management (:LaurelTrimManagement) R8 / ProGuard rules

# Preserve readable line numbers and source filenames in crash stack traces
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve Kotlin metadata & runtime annotations used by Hilt, Compose, and coroutines
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Hilt / Dagger entry points, ViewModels, and WorkManager / FCM components
-keep @dagger.hilt.EntryPoint interface * { *; }
-keep @dagger.hilt.android.lifecycle.HiltViewModel class * { *; }
-keep class studio.laureltrim.management.SalonApplication { *; }
-keep class studio.laureltrim.management.MainActivity { *; }
-keep class studio.laureltrim.data.PushDependencies { *; }
-keep class studio.laureltrim.data.DeviceWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class studio.laureltrim.data.SalonMessagingService { *; }

# R8 full mode: preserve reflectively instantiated no-arg constructors for Room (WorkManager's
# WorkDatabase_Impl) and Firebase ComponentRegistrar implementations whose bundled consumer rules
# keep only the class name without <init>().
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
}

# Jetpack Compose & ViewModel state holders
-keep class studio.laureltrim.presentation.ScreenState { *; }
-keep enum studio.laureltrim.presentation.Gate { *; }
-keep interface studio.laureltrim.presentation.Load { *; }
-keep class studio.laureltrim.presentation.Load$* { *; }

# Android Keystore / DataStore Preferences vault
-keep class studio.laureltrim.data.Vault { *; }
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}

# Client-side photo compression (ImageDecoder API 28+, BitmapFactory + framework ExifInterface API 26-27)
-keep class studio.laureltrim.data.PhotoCompressor { *; }
-keep class studio.laureltrim.data.CompressedPhoto { *; }
-dontwarn android.graphics.ImageDecoder
-dontwarn android.graphics.ImageDecoder$*
-dontwarn android.media.ExifInterface

# Domain, contract, and network models
-keep class studio.laureltrim.contract.ApiError { *; }
-keep class studio.laureltrim.domain.Session { *; }
-keep class studio.laureltrim.domain.BookingSelection { *; }
-keep class studio.laureltrim.domain.PeopleFilter { *; }
-keep class studio.laureltrim.domain.RefreshCache { *; }
-keep class studio.laureltrim.domain.AppointmentRequest { *; }
-keep class studio.laureltrim.domain.AppointmentQuote { *; }
-keep class studio.laureltrim.presentation.Choice { *; }
-keep class studio.laureltrim.presentation.Field { *; }

# OkHttp / Okio optional JVM/TLS platform references
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
-dontwarn okhttp3.internal.platform.**
