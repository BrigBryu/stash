import java.util.Properties

plugins { id("com.android.application") version "9.5.3" }

// Release signing key, kept outside the repo. Without it (e.g. in a fork), release builds use the debug key.
val keyProps = file("${System.getProperty("user.home")}/.android/stash-release.properties")
    .takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use(::load) } }

android {
    namespace = "io.github.brigbryu.stash"
    compileSdk = 37
    defaultConfig {
        applicationId = "io.github.brigbryu.stash"
        minSdk = 33
        targetSdk = 37
        versionCode = 2
        versionName = "1.1"
    }
    signingConfigs {
        if (keyProps != null) create("release") {
            storeFile = file(keyProps.getProperty("storeFile"))
            storePassword = keyProps.getProperty("storePassword")
            keyAlias = keyProps.getProperty("keyAlias")
            keyPassword = keyProps.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
}
