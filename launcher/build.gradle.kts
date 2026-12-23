plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "com.magmaslime.promptlauncher"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.magmaslime.promptlauncher"
        minSdk = 26
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
    }

    // Same fixed key as the compass app, so new builds install over old ones.
    signingConfigs {
        create("pirate") {
            storeFile = rootProject.file("app/pirate.keystore")
            storePassword = "yohoyoho"
            keyAlias = "pirate"
            keyPassword = "yohoyoho"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("pirate")
        }
        debug {
            signingConfig = signingConfigs.getByName("pirate")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test -> test.maxParallelForks = 3 }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
