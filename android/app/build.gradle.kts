import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// ---------------------------------------------------------------------------------------------
// Operator configuration — one lookup order for every setting:
//   1. Gradle property     ./gradlew assembleDebug -PsignalingUrl=wss://...
//   2. android/local.properties (git-ignored)   signalingUrl=wss://...
//   3. Environment variable                      SIGNALING_URL=wss://...
//   4. The default below
// ---------------------------------------------------------------------------------------------
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun config(name: String, env: String, default: String): String =
    (findProperty(name) as String?)?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty(name)?.takeIf { it.isNotBlank() }
        ?: System.getenv(env)?.takeIf { it.isNotBlank() }
        ?: default

// Without a coach server, learners add their own free Gemini key. If the signaling server is
// unreachable (or set to empty), calls fall back to the public ntfy.sh relay.
val coachServerUrl = config("coachServerUrl", "COACH_SERVER_URL", "")
// The project's own free Cloudflare Worker (deployed from /signaling). Override for your own fork.
val signalingUrl = config("signalingUrl", "SIGNALING_URL", "wss://easyenglish-signaling.easyenglish-signaling.workers.dev")

// ---------------------------------------------------------------------------------------------
// Release signing: android/key.properties (storeFile, storePassword, keyAlias, keyPassword)
// or EE_KEYSTORE_FILE / EE_KEYSTORE_PASSWORD / EE_KEY_ALIAS / EE_KEY_PASSWORD.
// Without either, release builds fall back to the debug key and the build says so.
// ---------------------------------------------------------------------------------------------
val keystoreProps = Properties().apply {
    val f = rootProject.file("key.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun signingValue(prop: String, env: String): String? =
    keystoreProps.getProperty(prop)?.takeIf { it.isNotBlank() } ?: System.getenv(env)?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("storeFile", "EE_KEYSTORE_FILE")
val releaseStorePassword = signingValue("storePassword", "EE_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "EE_KEY_ALIAS")
val releaseKeyPassword = signingValue("keyPassword", "EE_KEY_PASSWORD")
val hasReleaseKey = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword).all { it != null } &&
    file(releaseStoreFile!!).exists()

if (!hasReleaseKey && gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }) {
    logger.warn(
        "w: easy-english: no release key (android/key.properties or EE_KEYSTORE_* env). " +
            "The release APK will be signed with the DEBUG key — fine for testing, not for the stores.",
    )
}

fun quoted(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.easyenglish.app"
    compileSdk = 37

    defaultConfig {
        // Unchanged from the Flutter app so this build installs as an update over it.
        applicationId = "com.easyenglish.easy_english"
        minSdk = 26
        targetSdk = 36
        versionCode = 3 // the Flutter app shipped 1.1.0+2
        versionName = "2.0.0"

        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") } // no 32-bit x86 phones exist
        buildConfigField("String", "COACH_SERVER_URL", quoted(coachServerUrl))
        buildConfigField("String", "SIGNALING_URL", quoted(signalingUrl))
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        debug {
            // Lets a debug build sit next to the store build on the same phone.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        // Opt-in live test against the public ntfy.sh: ./gradlew testDebugUnitTest -Pntfy.live=true
        unitTests.all { it.systemProperty("ntfy.live", (findProperty("ntfy.live") as String?) ?: "false") }
    }

    lint {
        abortOnError = true
        // Versions are pinned on purpose (gradle/libs.versions.toml); don't nag about newer ones.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    // WebRTC ships a native library per CPU type. Build one small APK per type (plus a universal
    // one for sideloading). Play Store bundles (.aab) are split automatically.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }
}

// Compile with JDK 17 whatever JDK runs Gradle; Gradle provisions it if missing.
java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(17))
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.okhttp)
    implementation(libs.webrtc.android)
    implementation(libs.tink.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
