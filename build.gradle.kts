// LiteRT-LM needs Kotlin 2.4; the Android plugin brings an older compiler.
buildscript {
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21") }
}
plugins { id("com.android.application") version "9.5.3" apply false }
