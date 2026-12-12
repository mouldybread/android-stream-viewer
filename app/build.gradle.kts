import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Version rules (P6, #9).
//
// The version comes only from the release tag (vMAJOR.MINOR[.PATCH], no suffix). The release
// workflow passes it as -PCI_VERSION_NAME; a build without it uses the nearest v* tag in the git
// history, or 0.0.0 when there is none (a shallow clone has no tags).
//
//   versionCode = major * 1000000 + minor * 10000 + patch * 100 + build
//
// minor and patch are at most 99. build is the number of commits since the tag (from
// `git describe --long`), at most 99, so an untagged build installs over the release it came
// from. A build given a name with -P has build 0: it is a tag build or a dry run of one. The
// code is never below 1, because Android refuses 0 (a clone without tags). The codes are far
// above the old scheme (1.1.6 was 10106, now 1010600), so existing installs update.
val versionPattern = Regex("""^(\d+)\.(\d+)(?:\.(\d+))?$""")

fun gitOutput(vararg args: String): String? = try {
    providers.exec {
        commandLine(listOf("git") + args)
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim().ifEmpty { null }
} catch (e: Exception) {
    null
}

val describeMatch = Regex("""^v(.+)-(\d+)-g[0-9a-f]+$""")
    .matchEntire(gitOutput("describe", "--tags", "--long", "--match", "v[0-9]*") ?: "")
val tagVersion: String? = describeMatch?.groupValues?.get(1)
val commitsSinceTag: Int = describeMatch?.groupValues?.get(2)?.toIntOrNull() ?: 0
val requestedVersion: String? = providers.gradleProperty("CI_VERSION_NAME").orNull?.trim()?.removePrefix("v")

val appVersionName: String = requestedVersion ?: tagVersion ?: "0.0.0"
val versionParts = versionPattern.matchEntire(appVersionName)
    ?: throw GradleException("Version '$appVersionName' must look like MAJOR.MINOR or MAJOR.MINOR.PATCH")
val versionMajor = versionParts.groupValues[1].toInt()
val versionMinor = versionParts.groupValues[2].toInt()
val versionPatch = versionParts.groupValues[3].toIntOrNull() ?: 0
if (versionMinor > 99 || versionPatch > 99) {
    throw GradleException("Version '$appVersionName': minor and patch must be at most 99")
}
if (versionMajor > 2000) {
    throw GradleException("Version '$appVersionName': major must be at most 2000")
}

val versionBuild: Int = if (requestedVersion != null) 0 else minOf(commitsSinceTag, 99)
val appVersionCode: Int = maxOf(
    versionMajor * 1_000_000 + versionMinor * 10_000 + versionPatch * 100 + versionBuild,
    1
)

tasks.register("printVersion") {
    val name = appVersionName
    val code = appVersionCode
    doLast {
        println("versionName=$name")
        println("versionCode=$code")
    }
}

// Release signing is configured only when the signing variables are present, so PR and debug
// builds need no secrets.
val keystorePath: String = System.getenv("KEYSTORE_FILE") ?: "../keystore.jks"
val releaseSigningAvailable: Boolean =
    listOf("KEYSTORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD").all { !System.getenv(it).isNullOrEmpty() } &&
        file(keystorePath).exists()

android {
    namespace = "com.tpn.streamviewer"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.tpn.streamviewer"
        minSdk = 29
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // BuildConfig.DEBUG guards the test-only launch extras (see launch/DebugExtras.kt).
    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        if (releaseSigningAvailable) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (releaseSigningAvailable) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.webkit)
    implementation(libs.nanohttpd)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.rtsp)

    testImplementation(libs.junit)
    // The Android SDK's org.json is a stub on the JVM, so unit tests use the real library.
    testImplementation(libs.org.json)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
