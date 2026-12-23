import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.meetingnotes.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.meetingnotes.app"
        minSdk = 29
        targetSdk = 35
        // 1.0.0 baseline (2026-12-22 rebase); versionCode stays monotonic so
        // existing installs upgrade in place without losing meetings.
        versionCode = 30
        versionName = "1.0.5"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    // Release signing activates when keystore.properties exists in the project root
    // OR all RELEASE_* signing environment variables are provided (see
    // RELEASE-KEYSTORE.txt). Without either, release packaging fails closed.
    // Sideload builds that must upgrade in place over earlier debug-signed APKs
    // can opt in explicitly with -PmeetingNotesAllowDebugSigning=true.
    val allowDebugSigning = (findProperty("meetingNotesAllowDebugSigning") as String?)
        ?.equals("true", ignoreCase = true) == true
    val keystorePropertiesFile = rootProject.file("keystore.properties")
    val keystoreProperties = Properties().apply {
        if (keystorePropertiesFile.exists()) {
            keystorePropertiesFile.inputStream().use { load(it) }
        }
    }
    val envStoreFile = System.getenv("RELEASE_STORE_FILE")
    val envStorePassword = System.getenv("RELEASE_STORE_PASSWORD")
    val envKeyAlias = System.getenv("RELEASE_KEY_ALIAS")
    val envKeyPassword = System.getenv("RELEASE_KEY_PASSWORD")
    val hasEnvSigning = !envStoreFile.isNullOrBlank() &&
        !envStorePassword.isNullOrBlank() &&
        !envKeyAlias.isNullOrBlank() &&
        !envKeyPassword.isNullOrBlank()
    val hasReleaseSigning = keystorePropertiesFile.exists() || hasEnvSigning
    val buildsReleasePackage = gradle.startParameter.taskNames.any { raw ->
        val task = raw.substringAfterLast(':')
        task == "assemble" || task == "build" ||
            (task.contains("Release", ignoreCase = true) &&
                listOf("assemble", "bundle", "package", "install")
                    .any { task.startsWith(it, ignoreCase = true) })
    }
    if (!hasReleaseSigning && !allowDebugSigning && buildsReleasePackage) {
        throw GradleException(
            "Release signing is not configured. Create keystore.properties or set " +
                "RELEASE_STORE_FILE/RELEASE_STORE_PASSWORD/RELEASE_KEY_ALIAS/" +
                "RELEASE_KEY_PASSWORD (see RELEASE-KEYSTORE.txt), or pass " +
                "-PmeetingNotesAllowDebugSigning=true for an explicitly debug-signed sideload build."
        )
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("${System.getProperty("user.home")}/.android/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(
                    keystoreProperties.getProperty("storeFile")
                        ?: envStoreFile
                        ?: "release.jks"
                )
                storePassword = keystoreProperties.getProperty("storePassword")
                    ?: envStorePassword
                    ?: ""
                keyAlias = keystoreProperties.getProperty("keyAlias")
                    ?: envKeyAlias
                    ?: ""
                keyPassword = keystoreProperties.getProperty("keyPassword")
                    ?: envKeyPassword
                    ?: ""
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = when {
                hasReleaseSigning -> signingConfigs.getByName("release")
                allowDebugSigning -> signingConfigs.getByName("debug")
                else -> null
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.security:security-crypto:1.0.0")
    implementation("androidx.documentfile:documentfile:1.0.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("app.cash.turbine:turbine:1.2.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.room:room-testing:2.6.1")
}
