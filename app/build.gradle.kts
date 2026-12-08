plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Every GitHub build gets a higher version number, so new APKs install over old ones.
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "com.magmaslime.findwhatyouneed"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.magmaslime.findwhatyouneed"
        minSdk = 24
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
    }

    // Fixed key kept in the repo so every build can update the installed app.
    signingConfigs {
        create("pirate") {
            storeFile = file("pirate.keystore")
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

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}
