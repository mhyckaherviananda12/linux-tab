plugins {
    id("com.android.application")
}

android {
    namespace = "app.linuxtab"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.linuxtab"
        minSdk = 26
        // Sengaja 28 seperti Termux. Android 10 ke atas melarang menjalankan berkas
        // dari folder data aplikasi untuk target 29 ke atas, padahal proot dan Linux di dalamnya butuh itu.
        targetSdk = 28
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "2").toInt() + 1
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    // Kunci tetap supaya versi baru bisa dipasang menimpa versi lama.
    signingConfigs {
        create("tetap") {
            storeFile = file("kunci.jks")
            storePassword = "96aac3d65bc9761c"
            keyAlias = "kunci"
            keyPassword = "96aac3d65bc9761c"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("tetap")
        }
        debug {
            signingConfig = signingConfigs.getByName("tetap")
        }
    }

    androidResources {
        // rootfs sudah termampat xz, dan harus tetap utuh di APK supaya bisa dibaca bertahap
        noCompress += listOf("xz")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("org.apache.commons:commons-compress:1.26.2")
    implementation("org.tukaani:xz:1.10")
    implementation("com.github.mik3y:usb-serial-for-android:3.8.1")
}
