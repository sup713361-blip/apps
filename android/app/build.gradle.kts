plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Если файла нет (например, не загрузился на GitHub), сборка идёт с обычным отладочным ключом.
val debugKeystore = rootProject.file("debug.keystore")

android {
    namespace = "dev.reader.watch"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.reader.watch"
        minSdk = 28 // ImageDecoder: сам учитывает поворот фото
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    // Один и тот же ключ подписи при каждой сборке, иначе Android не даст обновить приложение
    // поверх старого, а вместе с ним пропадёт галерея.
    signingConfigs {
        if (debugKeystore.exists()) {
            getByName("debug") {
                storeFile = debugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
}
