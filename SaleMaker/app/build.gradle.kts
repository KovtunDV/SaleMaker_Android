plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "ru.kovtun.salemaker"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.kovtun.salemaker"
        minSdk = 26
        targetSdk = 35
        versionCode = 75
        versionName = "1.37.2"
        // ABI. По умолчанию — универсальная сборка (боевые устройства).
        // Переопределяется без правки файла:
        //   -Pabis=arm64-v8a        -> сборка только под arm64 (для мессенджеров, ~40 МБ)
        //   -Pabis=x86_64           -> сборка для эмулятора x86_64
        //   -Pabis=x86_64,arm64-v8a -> любые комбинации
        val abisOverride = (project.findProperty("abis") as String?)
            ?.split(',', ' ', ';')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() }
        ndk { abiFilters += abisOverride ?: listOf("arm64-v8a", "armeabi-v7a") }
    }

    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += setOf("META-INF/*.kotlin_module", "META-INF/DEPENDENCIES") }
}

dependencies {
    val compose = "2024.10.01"
    implementation(platform("androidx.compose:compose-bom:$compose"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")

    val camerax = "1.4.0"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:object-detection:17.0.2")
    implementation("org.yaml:snakeyaml:2.2")
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
