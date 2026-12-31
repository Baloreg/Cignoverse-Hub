plugins {
    id("com.android.application")
}
android {
    namespace = "it.cignoverse.hub"
    compileSdkVersion(37)
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "it.cignoverse.hub"
        minSdk = 26
        targetSdk = 35
        versionCode = 20
        versionName = "1.4.8"
    }
    buildTypes {
        release { isMinifyEnabled = false; isShrinkResources = false } // 1.4.8: niente R8, crash 1.4.7 da escludere
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    lint { checkReleaseBuilds = false; abortOnError = false }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}
dependencies {
    // Controllo aggiornamenti in background affidabile (Samsung inclusa).
    implementation("androidx.work:work-runtime:2.10.0")
}
// Solo Kotlin: niente sorgenti Java, il task javac su questa macchina
// cerca l'SDK in rete e fallisce offline.
tasks.matching { it.name == "compileReleaseJavaWithJavac" }.configureEach { enabled = false }
