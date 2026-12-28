plugins { id("com.android.application") }

android {
    namespace = "local.phonent"
    compileSdk = 36
    defaultConfig {
        applicationId = "local.phonent"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildTypes {
        // The test copy lives beside the real app and never touches its data.
        debug { applicationIdSuffix = ".test" }
        release {
            // Signed with the local debug key; keep that key, or updates will not install.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    lint { checkReleaseBuilds = false }
}

dependencies { implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0") }
