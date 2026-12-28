plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.julianwohlleber.betterreader"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.julianwohlleber.betterreader"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        // Only the two ABIs a phone has. Shipping x86 doubles the APK for an
        // emulator nobody will run a 114 MB model on.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    sourceSets["main"].assets.srcDirs(
        "src/main/assets",
        // The corpus and the voice model are shared with the iOS target
        // verbatim — they are plain files and need no conversion. Reading them
        // where they already live keeps one copy in the repository.
        "../../BetterReader/Resources",
    )

    androidResources {
        // The model is already quantised and `voices.bin` is raw float data:
        // deflating them buys nothing and costs the extraction pass real time.
        noCompress += listOf("onnx", "bin")
        ignoreAssetsPattern = "!.DS_Store:!.svn:!.git"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    // The corpus, the audio path and the voices.
    implementation(project(":core"))

    // The speech engine. :core compiles against it (compileOnly, because a
    // library module may not bundle a local .aar) and each application module
    // packages it. Fetched by android/tools/fetch-libs.sh; not in the
    // repository (48 MB).
    implementation(files(rootProject.file("core/libs/sherpa-onnx-1.13.8.aar")))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.foundation)
    implementation(libs.androidx.material3)
    implementation(libs.kotlinx.serialization.json)
}
