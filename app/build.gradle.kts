// App module build configuration for AgentBridge Hub
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

// --- Release signing --------------------------------------------------------
// The release keystore is injected through environment variables (CI secrets or a local shell).
// If any required value is missing (or the keystore file does not exist), the release build
// simply stays unsigned instead of failing.
val releaseKeystorePath: String? = System.getenv("RELEASE_KEYSTORE_PATH")
val releaseStorePassword: String? = System.getenv("RELEASE_STORE_PASSWORD")
val releaseKeyAlias: String? = System.getenv("RELEASE_KEY_ALIAS")
val releaseKeyPassword: String? = System.getenv("RELEASE_KEY_PASSWORD") ?: releaseStorePassword
val releaseStoreType: String = System.getenv("RELEASE_STORE_TYPE") ?: "PKCS12"
val releaseKeystoreFile = releaseKeystorePath?.let { file(it) }?.takeIf { it.isFile }
val releaseSigningConfigured: Boolean =
    releaseKeystoreFile != null &&
        !releaseStorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank()
// ---------------------------------------------------------------------------

android {
    namespace = "com.ridmark.agentbridgehub"
    compileSdk = 37

    buildFeatures {
        compose = true
        buildConfig = true
    }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                storeType = releaseStoreType
            }
        }
    }

    buildTypes {
        release {
            if (releaseSigningConfigured) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    defaultConfig {
        applicationId = "com.ridmark.agentbridgehub"
        minSdk = 26
        // targetSdk 28 — осознанно: Android 10+ запрещает приложениям с targetSdk >= 29
        // исполнять файлы из своего каталога данных (SELinux app_data_file:file execute),
        // а встроенной оболочке нужно запускать /bin/sh распакованного Alpine. Кроме того,
        // proot в домене untrusted_app (targetSdk 37) убивается SIGSYS на set_robust_list
        // (замерено пробой, syscall 99) — по той же причине Termux держит targetSdk 28.
        // Приложение распространяется APK-файлом, требований Play Store нет.
        targetSdk = 28
        versionCode = 145
        versionName = "1.0.144"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        // targetSdk 28 выбран осознанно (см. комментарий в defaultConfig): требование
        // Play Store к нам не относится, приложение ставится APK-файлом.
        disable += "ExpiredTargetSdkVersion"
    }

    packaging {
        jniLibs {
            // proot лежит в APK как libproot.so: Android 10+ запрещает exec из записываемого
            // каталога приложения, а nativeLibraryDir — разрешён. Для этого нужна распаковка.
            useLegacyPackaging = true
            // Это не библиотека, а исполняемый файл: strip его не трогаем.
            keepDebugSymbols += "**/libproot.so"
            keepDebugSymbols += "**/libprobe.so"
            keepDebugSymbols += "**/libprobe4.so"
            keepDebugSymbols += "**/libprobe5.so"
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            pickFirsts += "/META-INF/license/LICENSE.webbit.txt"
            pickFirsts += "/META-INF/license/LICENSE.jbzip2.txt"
            pickFirsts += "/META-INF/license/LICENSE.snappy.txt"
            pickFirsts += "/META-INF/license/LICENSE"
            pickFirsts += "/META-INF/license/LICENSE.txt"
            pickFirsts += "/META-INF/NOTICE"
            pickFirsts += "/META-INF/LICENSE*"
            pickFirsts += "/META-INF/license/**"
            pickFirsts += "/META-INF/INDEX.LIST"
        }
        excludes += "/META-INF/{*.kotlin_module,*.SF,*.DSA,*.RSA}"
        excludes += "/META-INF/versions/**"
            excludes += "/META-INF/native-image/**"
            excludes += "/META-INF/io.netty*"
    }
}

dependencies {
    // Compose BOM (latest)
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))

    // Compose & Material3 (versions managed by Compose BOM 2025.10.01 — compatible with AGP 8.13.1 + compileSdk 36)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.security:security-crypto:1.1.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.fragment:fragment-ktx:1.8.2")
    implementation("androidx.navigation:navigation-compose:2.8.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.animation:animation")

    // Room + KSP (Kotlin 2.2.20 → KSP 2.2.20-2.0.4)
    // §10 OCR: on-device text recognition (bundled model, no network call, no API key).
    implementation("com.google.mlkit:text-recognition:16.0.0")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    // DataStore Preferences
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // Ktor client
    implementation("io.ktor:ktor-client-core:3.6.2")
    implementation("io.ktor:ktor-client-okhttp:3.6.2")
    implementation("io.ktor:ktor-client-content-negotiation:3.6.2")
    implementation("io.ktor:ktor-client-logging:3.6.2")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.6.2")

    // Ktor server (Mode B: embedded server for external agents)
    implementation("io.ktor:ktor-server-core:3.6.2")
    implementation("io.ktor:ktor-server-netty:3.6.2")
    implementation("io.ktor:ktor-server-websockets:3.6.2")
    implementation("io.ktor:ktor-server-sse:3.6.2")


    // Shizuku API V23: privileged shell as the `shell` user; permission granted by the user
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // Timber logging
    implementation("com.jakewharton.timber:timber:5.0.1")

    // WorkManager
    implementation("androidx.work:work-runtime-ktx:2.10.1")

    // Lifecycle runtime
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
}