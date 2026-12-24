plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
val minor = System.getenv("VERSION_MINOR")?.toIntOrNull() ?: 0
android {
    namespace = "com.qwelsy.task"
    compileSdk = 35
    defaultConfig { applicationId = "com.qwelsy.task"; minSdk = 26; targetSdk = 35; versionCode = minor + 1; versionName = "1.$minor"
        buildConfigField("String", "REPO", "\"${System.getenv("GITHUB_REPOSITORY") ?: ""}\"")
    }
    signingConfigs { getByName("debug") {
        storeFile = file("debug.p12"); storeType = "pkcs12"; storePassword = "android"; keyAlias = "k"; keyPassword = "android"
    } }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")
}
