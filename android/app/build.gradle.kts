plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The device-side engine and package list live in ../shield so the PC/Termux
// scripts and the app share one source of truth. Copy them in as assets.
val shieldAssets = layout.buildDirectory.dir("generated/shieldAssets")
val copyShieldAssets by tasks.registering(Copy::class) {
    from(rootDir.resolve("../shield/device/fitz.sh"), rootDir.resolve("../shield/packages.txt"))
    into(shieldAssets)
}

android {
    namespace = "com.fitztv.shield"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.fitztv.shield"
        minSdk = 26
        targetSdk = 35
        versionCode = (findProperty("buildNumber") as String?)?.toInt() ?: 4
        versionName = "2.2"
    }

    signingConfigs {
        // The release key lives in GitHub Actions secrets (decoded to a file by the workflow);
        // it is not in the repo. Without it (local builds) the app is debug-signed.
        val ks = System.getenv("FITZ_KEYSTORE_FILE")
        if (ks != null) create("fitz") {
            storeFile = file(ks)
            storePassword = System.getenv("FITZ_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("FITZ_KEY_ALIAS")
            keyPassword = System.getenv("FITZ_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("fitz") ?: signingConfigs.getByName("debug")
        }
    }

    sourceSets.getByName("main").assets.srcDir(shieldAssets)

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

tasks.named("preBuild") { dependsOn(copyShieldAssets) }

dependencies {
    implementation("dev.mobile:dadb:1.2.10")
}
