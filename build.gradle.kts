plugins { id("com.android.application") version "9.5.3" }

android {
    namespace = "com.tinyplayer"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.tinyplayer"
        minSdk = 33
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug") // sideload only
        }
    }
}
