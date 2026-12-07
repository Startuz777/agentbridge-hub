// App module build configuration for AgentBridge Hub
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.ridmark.agentbridgehub"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ridmark.agentbridgehub"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        // Enable Jetpack Compose
        buildFeatures {
            compose = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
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
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    // DataStore Preferences
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // Ktor client
    implementation("io.ktor:ktor-client-core:3.6.2")
    implementation("io.ktor:ktor-client-okhttp:3.6.2")
    implementation("io.ktor:ktor-client-content-negotiation:3.6.2")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.6.2")

    // Timber logging
    implementation("com.jakewharton.timber:timber:5.0.1")

    // WorkManager
    implementation("androidx.work:work-runtime-ktx:2.10.1")

    // Lifecycle runtime
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
}

configurations.all {
    resolutionStrategy {
        // okhttp-android 5.5.1 requires compileSdk 37; force 4.12.0 compatible with compileSdk 36
        force("com.squareup.okhttp3:okhttp-android:4.12.0")
    }
}