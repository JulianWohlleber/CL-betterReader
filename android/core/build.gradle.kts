plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

// Everything both readers share: the corpus, the audio path and the voices.
// The phone reader (`:app`) and the e-ink reader (`:eink`) differ almost
// entirely in their UI — nearly every rule an e-ink screen imposes contradicts
// the phone view — but not at all in how a book is parsed or spoken. Splitting
// here rather than duplicating is what keeps one measured audio path instead of
// two that drift.
android {
    namespace = "com.julianwohlleber.betterreader.core"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Fetched by android/tools/fetch-libs.sh; not in the repository (48 MB).
    //
    // 1.13.8 rather than 2.0.2, and that is the decision this version of the
    // project turns on: 2.x dropped the espeak-ng frontend, so every piper
    // voice returns zero samples under it and the reader could speak English
    // only. 1.13.8 still carries espeak-ng compiled in — `strings` on
    // `libsherpa-onnx-jni.so` shows `CallPhonemizeEspeak` and
    // `Failed to initialize espeak-ng with data dir` — and it ships all four
    // ABIs, Supertonic and Kokoro included. Nothing is given up by moving back.
    //
    // `compileOnly` because a library module may not *bundle* a local .aar —
    // the Android plugin refuses it outright, since the classes and resources
    // inside it would silently not make it into the resulting AAR. So :core
    // compiles against the engine and each application module packages it.
    compileOnly(files("libs/sherpa-onnx-1.13.8.aar"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.serialization.json)

    // Only the text half of Compose, for ChapterPaginator: a page is measured
    // against the real viewport by the engine that will draw it, which means
    // AnnotatedString and TextMeasurer live down here with the book. The rest
    // of Compose belongs to the two readers, which share none of it.
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.ui.text)
}
