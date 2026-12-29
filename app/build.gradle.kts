plugins { id("com.android.application") }

// The release key stays outside the repository: in ~/.gradle/gradle.properties or the environment.
val key = listOf("PHONENT_KEY_FILE", "PHONENT_KEY_PASSWORD", "PHONENT_KEY_ALIAS").associateWith { providers.gradleProperty(it).orElse(providers.environmentVariable(it)).orNull.orEmpty() }

android {
    namespace = "local.phonent"
    compileSdk = 36
    defaultConfig {
        applicationId = "local.phonent"
        minSdk = 33
        targetSdk = 36
        versionCode = 2
        versionName = "1.1"
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        if (key.values.all { it.isNotEmpty() }) create("release") {
            storeFile = file(key.getValue("PHONENT_KEY_FILE"))
            storePassword = key.getValue("PHONENT_KEY_PASSWORD")
            keyAlias = key.getValue("PHONENT_KEY_ALIAS")
            keyPassword = key.getValue("PHONENT_KEY_PASSWORD")
        }
    }
    buildTypes {
        // The test copy lives beside the real app and never touches its data.
        debug {
            applicationIdSuffix = ".test"
            // Virtual phones on a PC need this one: ./gradlew assembleDebug -PvirtualPhone
            if (providers.gradleProperty("virtualPhone").isPresent) ndk { abiFilters += "x86_64" }
        }
        release { signingConfig = signingConfigs.findByName("release") }
    }
    lint { checkReleaseBuilds = false }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // The test phone's TLS reads the address of its connection.
        unitTests.all { it.maxParallelForks = 2; it.jvmArgs("--add-opens=java.base/java.net=ALL-UNNAMED") }
    }
}

dependencies {
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}

tasks.matching { it.name == "packageRelease" }.configureEach {
    val missing = key.filterValues { it.isEmpty() }.keys.joinToString()
    doFirst { if (missing.isNotEmpty()) throw GradleException("No release key: set $missing in ~/.gradle/gradle.properties or the environment. The README explains how.") }
}
