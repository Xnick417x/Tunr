import java.security.SecureRandom

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The Last.fm key and secret, only from the environment and masked, so neither is in the repo. Without them Last.fm isn't shown.
val lastFm: Pair<String, String> = run {
    val both = listOf("TUNR_LASTFM_KEY", "TUNR_LASTFM_SECRET").map { providers.environmentVariable(it).orNull?.trim().orEmpty() }
    val plain = if (both.any { it.isEmpty() }) ByteArray(0) else both.joinToString("\n").toByteArray()
    val pad = ByteArray(plain.size).also { SecureRandom().nextBytes(it) }
    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    hex(ByteArray(plain.size) { (plain[it].toInt() xor pad[it].toInt()).toByte() }) to hex(pad)
}

android {
    namespace = "io.github.xnick417x.tunr"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.xnick417x.tunr"
        minSdk = 31
        targetSdk = 36
        versionCode = 100500
        versionName = "0.1.5"
        buildConfigField("String", "LASTFM_MASKED", "\"${lastFm.first}\"")
        buildConfigField("String", "LASTFM_PAD", "\"${lastFm.second}\"")
        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

    // The desktop app's own fonts, which its themes use too.
    sourceSets["main"].assets.directories += "../../assets/fonts"
    androidResources { ignoreAssetsPattern = "!*.txt:!*.md" }

    // F-Droid refuses the encrypted list of libraries that Gradle adds for Google Play.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    lint {
        checkReleaseBuilds = false
        // Media3's opt-in is given below for the whole app.
        disable += "UnsafeOptInUsageError"
    }
}

kotlin {
    compilerOptions {
        optIn.addAll(
            "androidx.media3.common.util.UnstableApi",
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "androidx.compose.foundation.layout.ExperimentalLayoutApi",
        )
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.work)
    implementation(libs.androidx.webkit)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.session)
    implementation(libs.coil.compose)
    implementation(libs.coil.network)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
