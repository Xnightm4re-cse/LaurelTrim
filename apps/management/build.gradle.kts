import java.util.Properties
import org.gradle.api.GradleException

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use(::load)
}

fun releaseSetting(name: String): String =
    providers.environmentVariable(name).orNull?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty(name)?.takeIf { it.isNotBlank() }
        ?: ""

val releaseStoreFile = releaseSetting("LAUREL_RELEASE_STORE_FILE")
val releaseStorePassword = releaseSetting("LAUREL_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = releaseSetting("LAUREL_RELEASE_KEY_ALIAS")
val releaseKeyPassword = releaseSetting("LAUREL_RELEASE_KEY_PASSWORD")

val missingReleaseSettings = buildList {
    if (releaseStoreFile.isBlank()) add("LAUREL_RELEASE_STORE_FILE")
    if (releaseStorePassword.isBlank()) add("LAUREL_RELEASE_STORE_PASSWORD")
    if (releaseKeyAlias.isBlank()) add("LAUREL_RELEASE_KEY_ALIAS")
    if (releaseKeyPassword.isBlank()) add("LAUREL_RELEASE_KEY_PASSWORD")
}
val releaseRequested = gradle.startParameter.taskNames.any { it.contains("release", ignoreCase = true) }

if (releaseRequested) {
    if (missingReleaseSettings.isNotEmpty()) {
        throw GradleException(
            "Release build requires signing properties (${missingReleaseSettings.joinToString(", ")}) " +
                "in environment variables or untracked local.properties."
        )
    }
    val resolvedStore = rootProject.file(releaseStoreFile)
    if (!resolvedStore.isFile) {
        throw GradleException(
            "LAUREL_RELEASE_STORE_FILE does not point to an existing keystore file: ${resolvedStore.path}"
        )
    }
}

android {
    namespace = "studio.laureltrim.management"
    compileSdk { version = release(37) }
    defaultConfig {
        applicationId = "studio.laureltrim.management"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (missingReleaseSettings.isEmpty()) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (missingReleaseSettings.isEmpty()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
dependencies {
    implementation(project(":core"))
    implementation("com.google.dagger:hilt-android:2.59.2")
    ksp("com.google.dagger:hilt-compiler:2.59.2")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(platform(libs.androidx.compose.bom))
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
configurations.matching { it.name.contains("AndroidTest") }.configureEach {
    resolutionStrategy.force(
        "androidx.concurrent:concurrent-futures:1.1.0",
        "androidx.concurrent:concurrent-futures-ktx:1.1.0",
    )
}
