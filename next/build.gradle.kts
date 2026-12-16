plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// StreamLink Next (the rebuild, see docs/rebuild/PLAN.md). Until the user moves the Lab release over to it, it is
// built on every push as an artifact only, under its own id so it can never replace an installed app by accident.
// With -PnextChannel=lab it takes the Lab app's place: same id, same updater channel (only once the user OKs it).
val channel = (findProperty("nextChannel") as String?) ?: "next"
val isLab = channel == "lab"

android {
    namespace = "com.streamlink.next"
    compileSdk = 36

    defaultConfig {
        applicationId = if (isLab) "com.streamlink.tv.lab" else "com.streamlink.tv.next"
        manifestPlaceholders["appLabel"] = "StreamLink Next"
        minSdk = 26
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "2.0.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
        buildConfigField("String", "CHANNEL", "\"${if (isLab) "lab" else "next"}\"")
        // Unsplash Access Key for city photos on the featured card (Actions secret UNSPLASH_ACCESS_KEY). Empty turns them off.
        val unsplash = (System.getenv("UNSPLASH_ACCESS_KEY") ?: "").filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        buildConfigField("String", "UNSPLASH_KEY", "\"$unsplash\"")
    }

    signingConfigs {
        create("release") {
            // Same key as the other apps (Actions secrets), so Next can update the Lab app in place.
            val pass = System.getenv("SIGNING_PASSWORD") ?: ""
            storeFile = System.getenv("SIGNING_KEYSTORE_PATH")?.let { file(it) } ?: file("missing-signing-key")
            storePassword = pass
            keyAlias = "streamlink"
            keyPassword = pass
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    // The page scripts are shared with Sports (one copy, one set of harnesses).
    sourceSets["main"].assets.srcDirs("src/main/assets", "../app/src/main/assets")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        buildConfig = true
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
        disable += setOf("SetTextI18n", "HardcodedText")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    val media3 = "1.11.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-cronet:$media3")
    implementation("com.google.android.gms:play-services-cronet:18.1.1")
    implementation("com.google.zxing:core:3.5.4")
    implementation("androidx.webkit:webkit:1.18.0")
    testImplementation("junit:junit:4.13.2")
}
