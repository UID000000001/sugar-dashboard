import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.uid000000001.sugardashboard"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.uid000000001.sugardashboard"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val releaseKeystorePath = System.getenv("SUGAR_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
        ?: rootProject.file("sugar-release.jks").takeIf { it.exists() }?.absolutePath

    signingConfigs {
        if (releaseKeystorePath != null && File(releaseKeystorePath).exists()) {
            create("release") {
                storeFile = File(releaseKeystorePath)
                storePassword = System.getenv("SUGAR_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
                    ?: "sugar-dashboard-release"
                keyAlias = System.getenv("SUGAR_KEY_ALIAS")?.takeIf { it.isNotBlank() }
                    ?: "sugar"
                keyPassword = System.getenv("SUGAR_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
                    ?: "sugar-dashboard-release"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val releaseSigning = signingConfigs.findByName("release")
            if (releaseSigning != null) {
                signingConfig = releaseSigning
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")
}
