plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

/**
 * The two books and the espeak-ng phoneme tables, out of the resources the iOS
 * target already carries.
 *
 * Copied rather than pointed at: that folder also holds the ~300 MB of Kokoro
 * and high-tier piper weights the iOS build needs and this one does not, and
 * naming it as an assets directory would put every one of them in the APK.
 *
 * Declared before `android { }` so the assets source set can be given the task
 * itself. Gradle then infers the dependency for every task that reads the
 * folder — including lint's, which is not a build step anyone would think to
 * wire up by hand and which fails the release build if it is missed.
 */
val prepareSharedAssets by tasks.registering(Sync::class) {
    description = "Copies the books and the espeak-ng tables out of the shared iOS resources."
    into(layout.buildDirectory.dir("generated/sharedAssets"))
    from("../../ACIMAudio/Resources") {
        include("acim.json", "faust.json")
    }
    from("../../ACIMAudio/Resources/espeak-ng-data") {
        into("espeak-ng-data")
    }
}

// The reader for an e-ink phone — built for the Mudita Kompakt: 4.3", 800x480,
// MediaTek Helio A22 (4 x Cortex-A53), MuditaOS K.
//
// A sibling of `:app` rather than a flavour of it, because the two share the
// whole audio path and almost none of the view. Nearly every rule an electronic
// paper screen imposes contradicts the phone view: no swipes, no animation, no
// grey, no marker moving thirty times a second. `:core` holds what they share.
android {
    namespace = "com.julianwohlleber.acimreader.eink"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.julianwohlleber.betterreader.eink"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        // Both, because the target device's ABI list has not been read off it.
        // A 32-bit-only system would simply refuse an arm64-only APK, and the
        // second ABI costs 22 MB against an install that cannot be retried
        // quickly from here.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // The voices, and the books and phoneme tables prepareSharedAssets copies.
    sourceSets["main"].assets.srcDirs("src/main/assets", prepareSharedAssets)

    androidResources {
        // Already-quantised weights and raw float data: deflating them buys
        // nothing and costs the extraction pass real time.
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
}
