plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "it.cignoverse.hub"
    compileSdk = 35
    defaultConfig {
        applicationId = "it.cignoverse.hub"
        minSdk = 26
        targetSdk = 35
        versionCode = 19
        versionName = "1.4.7"
    }
    buildTypes {
        release { isMinifyEnabled = true; isShrinkResources = true }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}
dependencies {
    // Controllo aggiornamenti in background affidabile (Samsung inclusa).
    implementation("androidx.work:work-runtime:2.10.0")
}
