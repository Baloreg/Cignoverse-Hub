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
        versionCode = 26
        versionName = "1.5.2"
    }
    buildTypes {
        release { isMinifyEnabled = false; isShrinkResources = false } // niente R8: crash 1.4.7 da escludere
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

// 1.5.2: banner aggiornamento tolto da Home/App, avviso completo solo in Impostazioni (dialogo all'apertura invariato).
// 1.5.1: crash avvio NoClassDefFound androidx.startup.R$string.
// Build manuale: il dex deve includere anche R.jar (compile_and_runtime_r_class_jar),
// altrimenti mancano tutte le classi R delle librerie e InitializationProvider crasha.
