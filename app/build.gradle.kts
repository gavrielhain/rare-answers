import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val signingProps = Properties().apply {
    rootProject.file("signing/signing.properties").inputStream().use { load(it) }
}

android {
    namespace = "com.rareanswers.app"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.rareanswers.app"
        minSdk = 30
        targetSdk = 36
        val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionCode = run
        versionName = "1.0.$run"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // arm64 for phones. The CI emulator needs x86_64, which would make the download much larger.
        ndk { abiFilters += if (providers.gradleProperty("emulator").isPresent) "x86_64" else "arm64-v8a" }
    }

    signingConfigs {
        create("fixed") {
            storeFile = rootProject.file("signing/release.keystore")
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("fixed")
        }
        debug {
            signingConfig = signingConfigs.getByName("fixed")
        }
        // Android runs debuggable apps many times slower, so times are measured in a build like the released one.
        create("measured") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }
    if (providers.gradleProperty("measured").isPresent) testBuildType = "measured"

    androidResources {
        // Read through file descriptors, so they must stay uncompressed.
        noCompress += listOf("traineddata", "onnx", "bin")
    }

    // The libraries are large, and compressed they make the download 30 MB smaller.
    packaging { jniLibs { useLegacyPackaging = true } }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The same pictures are read by the tests on the computer and on the phone.
    sourceSets.getByName("androidTest").assets.directories.add("src/test/resources/screens")

    lint {
        checkReleaseBuilds = false
    }

    testOptions.unitTests.all {
        it.inputs.file("src/main/assets/answers.db")
        it.inputs.dir("src/main/assets/model")
        it.maxHeapSize = "2g"
        it.testLogging { showStandardStreams = true }
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.runtime)
    implementation(libs.savedstate)
    implementation(libs.coroutines.android)
    implementation(libs.tesseract)
    implementation(libs.onnxruntime.android)

    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.ext)
    testImplementation(libs.junit)
    testImplementation(libs.sqlite.jdbc)
    testImplementation(libs.json)
    testImplementation(libs.onnxruntime.jvm)
}
