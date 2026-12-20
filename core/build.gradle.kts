import java.util.Properties
import java.util.Base64

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

val localConfig = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use(::load)
}
fun config(name: String): String = providers.environmentVariable(name).orNull
    ?: localConfig.getProperty(name).orEmpty()
fun quoted(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "studio.laureltrim.core"
    compileSdk { version = release(37) }
    defaultConfig { minSdk = 26; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    buildFeatures { compose = true; buildConfig = true }
    buildTypes.configureEach {
        val environment = name.uppercase()
        for (key in listOf("SUPABASE_URL", "SUPABASE_KEY", "FIREBASE_API_KEY", "FIREBASE_PROJECT_ID",
            "FIREBASE_SENDER_ID", "FIREBASE_CUSTOMER_APP_ID", "FIREBASE_MANAGEMENT_APP_ID")) {
            val value = config("LAUREL_" + environment + "_" + key).ifBlank { config("LAUREL_" + key) }
            if (key == "SUPABASE_KEY" && value.isNotBlank()) {
                val payload = value.split('.').getOrNull(1)?.let {
                    runCatching { String(Base64.getUrlDecoder().decode(it)) }.getOrNull()
                }.orEmpty()
                require(!value.startsWith("sb_secret_") && !payload.contains("service_role")) { "Use a Supabase publishable or anon key" }
            }
            buildConfigField("String", key, quoted(value))
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
dependencies {
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.material3)
    api(libs.androidx.activity.compose)
    api("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.navigation:navigation-compose:2.9.7")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("com.google.firebase:firebase-messaging:24.1.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.zxing:core:3.5.3")
    api("com.google.dagger:hilt-android:2.59.2")
    ksp("com.google.dagger:hilt-compiler:2.59.2")
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(platform(libs.androidx.compose.bom))
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
