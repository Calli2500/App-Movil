// Plugins: compilador de Android y servicios de Google (lee google-services.json para Firebase)
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.google.services)
}

// Configuración general de la app
android {
    namespace = "com.example.cuicatl"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.cuicatl"
        minSdk = 27     // Android 8.1: versión mínima compatible
        targetSdk = 37  // versión de Android para la que está probada la app
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Tipos de compilación: "debug" (pruebas en el teléfono) y "release" (versión final)
    buildTypes {
        release {
            // R8: reduce y optimiza código y recursos en la versión final.
            // Las reglas extra están en app/src/main/keepRules/cuicatl.keep
            optimization {
                enable = true
            }
        }
    }
    // Versión de Java usada al compilar
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

// Bibliotecas que usa la app
dependencies {
    // Base de la interfaz (AndroidX y Material)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    // Pruebas (por ahora sin usar)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    // Audio: conversión a MP3 (LAME) y notificación/controles multimedia
    implementation(libs.androidlame)
    implementation(libs.androidx.media)
    // Cuenta opcional: Firebase (la BoM fija las versiones compatibles entre sí)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    // Reproductor de video (pestaña Videos)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
}