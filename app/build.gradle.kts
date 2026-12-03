import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

/**
 * Release signing lives in `keystore.properties` next to this file, which is
 * git-ignored:
 *
 *     storeFile=C:/keys/BoardLens.jks
 *     storePassword=...
 *     keyAlias=upload
 *     keyPassword=...
 *
 * Without it the release build is produced unsigned, which is what you want for
 * an AAB that Play will re-sign with App Signing.
 */
val keystoreProperties = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.boardlens.viewer"
    compileSdk = 37
    compileSdkMinor = 1
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "com.boardlens.viewer"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-fexceptions", "-frtti")
            }
        }
    }

    signingConfigs {
        if (keystoreProperties.isNotEmpty()) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // R8 is what keeps the APK small next to the 4 MB native core, and
            // Compose is designed for it. The JNI bridge is kept explicitly in
            // proguard-rules.pro: renaming BoardNative would break every symbol
            // the .so registers, and the failure is a crash on first open.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = when {
                keystoreProperties.isNotEmpty() -> signingConfigs.getByName("release")
                // Opt-in only: lets a minified release be installed on a phone to
                // prove R8 did not break the JNI bridge. Never upload this.
                providers.gradleProperty("obv.signReleaseWithDebug").isPresent ->
                    signingConfigs.getByName("debug")
                else -> null
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    buildFeatures {
        compose = true
        // AboutSheet reads BuildConfig.VERSION_NAME; AGP 9 keeps this off unless
        // it is asked for.
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

tasks.withType<Test>().configureEach {
    // Lets a local corpus of real boardviews drive the parser tests without the
    // files being in the repository: gradlew testDebugUnitTest -Dobv.corpus="D:\boards".
    systemProperty("obv.corpus", System.getProperty("obv.corpus", ""))
    maxHeapSize = "3g"
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
}
