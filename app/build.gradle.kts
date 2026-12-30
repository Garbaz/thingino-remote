import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.aboutlibraries.android)
}

// Release signing: from the environment in CI, from ~/.android/thingino-remote-release.properties
// locally (storeFile relative to that file). Without either, the release APK stays unsigned, as
// F-Droid builds it.
val releaseSigning: Map<String, String>? = run {
    val env = mapOf(
        "storeFile" to "RELEASE_KEYSTORE",
        "storePassword" to "RELEASE_KEYSTORE_PASSWORD",
        "keyAlias" to "RELEASE_KEY_ALIAS",
        "keyPassword" to "RELEASE_KEY_PASSWORD",
    )
    val file = File(System.getProperty("user.home"), ".android/thingino-remote-release.properties")
    when {
        System.getenv("RELEASE_KEYSTORE") != null ->
            env.mapValues { (_, name) -> System.getenv(name) ?: error("Release signing: $name is not set") }
        file.isFile -> {
            val props = Properties().apply { file.reader().use(::load) }
            env.keys.associateWith { props.getProperty(it) ?: error("$file has no $it") }
                .let { it + ("storeFile" to file.resolveSibling(it.getValue("storeFile")).path) }
        }
        else -> null
    }
}

android {
    namespace = "io.github.garbaz.thinginoremote"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "io.github.garbaz.thinginoremote"
        minSdk = 29
        targetSdk = 37
        // Set by scripts/release.sh, which tags the release v<versionName>; F-Droid reads both
        // values from the tagged source.
        versionCode = 6
        versionName = "0.2.0-dev.1"
    }

    signingConfigs {
        if (releaseSigning != null) {
            create("release") {
                storeFile = file(releaseSigning.getValue("storeFile"))
                storePassword = releaseSigning.getValue("storePassword")
                keyAlias = releaseSigning.getValue("keyAlias")
                keyPassword = releaseSigning.getValue("keyPassword")
            }
        }
    }

    buildTypes {
        // A separate app, so it installs next to the release build.
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            optimization {
                enable = true
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        // Robolectric gives Media3 the Android runtime it needs.
        unitTests.isIncludeAndroidResources = true
    }

    // The dependency list AGP embeds is encrypted for Google; F-Droid and IzzyOnDroid ask to drop it.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.rtsp)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.inspector)
    implementation(libs.androidx.media3.muxer)
    implementation(libs.aboutlibraries.compose.m3)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}

aboutLibraries {
    // Builds must not depend on the network, F-Droid's run offline.
    offlineMode = true
}
