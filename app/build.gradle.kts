import com.android.build.api.variant.HasHostTestsBuilder
import com.android.build.api.variant.HostTestBuilder
import java.io.File

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

fun computeAppVersionCode(repoRoot: File): Int {
    val gitCommitCount = runCatching {
        val proc = ProcessBuilder("git", "rev-list", "--count", "HEAD")
            .directory(repoRoot)
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().use { it.readText() }.trim()
        if (proc.waitFor() == 0) output.toIntOrNull() else null
    }.getOrNull()

    if (gitCommitCount != null && gitCommitCount > 1) {
        return gitCommitCount
    }

    val ciRunFallback = System.getenv("GITHUB_RUN_NUMBER")
        ?.trim()
        ?.toIntOrNull()
        ?.takeIf { it in 1..(Int.MAX_VALUE - 100) }
        ?.plus(100)

    return (ciRunFallback ?: gitCommitCount ?: 2).coerceAtLeast(2)
}

android {
    namespace = "com.robinworld.runtracker"
    compileSdk = 35

    val appVersionCode = computeAppVersionCode(rootDir)

    defaultConfig {
        applicationId = "com.robinworld.runtracker"
        minSdk = 29
        targetSdk = 35
        versionCode = appVersionCode
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val buildSha: String = run {
            val envSha = System.getenv("GITHUB_SHA")?.trim()?.take(7)?.takeIf { it.isNotEmpty() }
            if (envSha != null) {
                envSha
            } else {
                runCatching {
                    val proc = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
                        .directory(rootDir)
                        .redirectErrorStream(true)
                        .start()
                    val output = proc.inputStream.bufferedReader().use { it.readText() }.trim()
                    if (proc.waitFor() == 0 && output.matches(Regex("[0-9a-fA-F]{4,40}"))) {
                        output.take(7)
                    } else {
                        "local"
                    }
                }.getOrDefault("local")
            }
        }.replace(Regex("[^0-9a-zA-Z._-]"), "")
            .ifEmpty { "local" }

        buildConfigField("String", "BUILD_SHA", "\"$buildSha\"")
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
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
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty(
                    "robolectric.dependency.repo.url",
                    "https://maven-central.storage-download.googleapis.com/maven2",
                )
                it.systemProperty("robolectric.dependency.repo.id", "google-maven-central")
            }
        }
    }
}

androidComponents {
    beforeVariants(selector().withBuildType("release")) { variantBuilder ->
        (variantBuilder as? HasHostTestsBuilder)
            ?.hostTests
            ?.get(HostTestBuilder.UNIT_TEST_TYPE)
            ?.enable = false
    }
}

ksp {
    arg("room.incremental", "true")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.play.services.location)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.core.ktx)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.androidx.room.testing)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.hilt.android.testing)
    kspTest(libs.hilt.compiler)
}
