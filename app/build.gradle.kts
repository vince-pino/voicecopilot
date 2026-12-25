plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
}

android {
    namespace = "com.voicepilot"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.voicepilot"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        // Three kinds of phone, so it installs on old and cheap hardware too.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    flavorDimensions += "key"
    productFlavors {
        // Built by GitHub Actions from a secret: you can talk to it at once.
        create("bundled") {
            dimension = "key"
            resValue("string", "gemini_api_key", "\"\"")
            manifestPlaceholders["allowCleartext"] = "false"
        }
        // For anyone without Actions: paste your own key after installing.
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug") // replace with a real keystore before publishing
        }
    }

    buildFeatures {
        buildConfig = true
        resValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    packaging {
        resources.excludes += setOf("META-INF/*.version", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    // Speaker recognition, offline. Downloaded and checksum-verified by the build.
    implementation(files("libs/sherpa-onnx.aar"))
    testImplementation("junit:junit:4.13.2")
}
