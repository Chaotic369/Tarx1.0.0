plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}
// Zip uploads only add and overwrite files, so clear what was removed before it can reach the build.
delete(listOf("WordEngine", "TfEngine", "TrainEngine", "LiveSpotter", "WordTokens", "AudioFeed", "Resampler").map { "src/main/java/com/tarx/app/sound/$it.kt" })
delete("src/main/assets/kws", "src/main/assets/tfw", "src/main/assets/oww")
delete("src/main/java/com/tarx/app/assistant/OpenWakeWordService.kt", "src/main/java/com/tarx/app/assistant/WakeWordService.kt", "src/main/java/com/tarx/app/browser/LyricsCard.kt", "src/main/java/com/tarx/app/executor/MorphPanel.kt", "src/main/java/com/tarx/app/executor/SpokenSearch.kt")

val verCode = (project.findProperty("verCode") as String?)?.toIntOrNull() ?: 1
val verName = (project.findProperty("verName") as String?) ?: "1.0.0"

android {
    signingConfigs {
        create("release") {
            val ks = file("dev-signing.jks")
            if (ks.exists()) {
                storeFile = ks
                // Prefer CI secrets / local properties; the old values stay as a fallback so existing builds keep working.
                // An unset GitHub secret arrives as "", so blanks count as missing.
                fun env(n: String) = System.getenv(n)?.takeIf { it.isNotBlank() }
                val ksPass = env("TARX_KS_PASS") ?: (project.findProperty("tarxKsPass") as String?)?.takeIf { it.isNotBlank() } ?: "selfpatch123"
                storePassword = ksPass
                keyAlias = env("TARX_KEY_ALIAS") ?: "selfpatch"
                keyPassword = env("TARX_KEY_PASS") ?: ksPass
            }
        }
    }

    namespace = "com.tarx.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.tarx.app"
        minSdk = 26
        targetSdk = 35
        versionCode = verCode
        versionName = verName
        ndk { abiFilters += ((project.findProperty("abi") as String?)?.split(",") ?: listOf("arm64-v8a")) }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    defaultConfig { externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_shared" } } }
    flavorDimensions += "dist"
    productFlavors {
        create("play") { dimension = "dist"; applicationIdSuffix = ".play"; buildConfigField("boolean", "ALL_PACKAGES", "false") }
        create("personal") { dimension = "dist"; buildConfigField("boolean", "ALL_PACKAGES", "true") }
    }
    buildFeatures { buildConfig = true; prefab = true }
    compileOptions { isCoreLibraryDesugaringEnabled = true; sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
    androidResources { noCompress += listOf("task", "bin") }
    packaging { jniLibs { pickFirsts += "**/libc++_shared.so" }; resources { excludes += listOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "OSGI-INF/**", "plugin.properties", "about.html") } }
}
dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.room.runtime); implementation(libs.room.ktx); ksp(libs.room.compiler)
    implementation(libs.datastore)
    implementation(libs.coroutines)
    implementation(libs.serialization)
    implementation(libs.okhttp)
    implementation("org.jsoup:jsoup:1.18.1")   // reads web pages for fetch and research
    implementation(libs.mlkit.text)
    implementation("com.google.mlkit:text-recognition-devanagari:16.0.1")
    implementation(libs.mediapipe.genai)
    implementation(libs.jgit)
    implementation("com.alphacephei:vosk-android:0.3.47")   // song words: offline play / stop / pause
    implementation("com.google.oboe:oboe:1.9.3")   // sound triggers: low-latency capture
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    // native song player: personal build only (NewPipeExtractor is GPL-3.0)
    "personalImplementation"("androidx.media3:media3-exoplayer:1.8.0")
    "personalImplementation"("androidx.media3:media3-datasource:1.8.0")   // saved song audio
    "personalImplementation"("androidx.media3:media3-database:1.8.0")
    "personalImplementation"("com.github.teamnewpipe:NewPipeExtractor:v0.27.1")
}
