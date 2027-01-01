import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
    id("com.chaquo.python")
}


val releaseKeystorePropsFile = rootProject.file("keystore/keystore.properties")
val releaseKeystoreProps = Properties().apply {
    if (releaseKeystorePropsFile.isFile) {
        FileInputStream(releaseKeystorePropsFile).use { load(it) }
    }
}
val hasReleaseKeystore = releaseKeystorePropsFile.isFile &&
    releaseKeystoreProps.getProperty("storeFile")?.let { rootProject.file(it).isFile } == true

android {
    namespace = "com.tubeflow.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.tubeflow.app"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(
                    releaseKeystoreProps.getProperty("storeFile")
                )
                storePassword = releaseKeystoreProps.getProperty("storePassword")
                keyAlias = releaseKeystoreProps.getProperty("keyAlias")
                keyPassword = releaseKeystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Signed with the local release keystore when keystore/keystore.properties is present.
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

chaquopy {
    defaultConfig {
        version = "3.14"
        buildPython("/home/dulop/tools/py314/bin/python3")
        pip {
            // Base yt-dlp only needs certifi + yt-dlp-ejs for this app. Optional extras
            // (requests/urllib3/websockets/mutagen) are unused and bloat the APK.
            install("yt-dlp==2026.12.12")
            install("yt-dlp-ejs==0.9.0")
            install("certifi")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.2.0")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.9.2")
    implementation("androidx.activity:activity-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.navigation:navigation-fragment-ktx:2.10.2")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.2")
    implementation("androidx.media3:media3-exoplayer-dash:1.11.2")
    implementation("androidx.media3:media3-session:1.11.2")
    implementation("androidx.media3:media3-ui:1.11.2")

    implementation("io.coil-kt.coil3:coil:3.5.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.5.0")
}

// TubeFlow is a YouTube client. Keep yt-dlp's real extraction engine but drop the ~950
// extractors for unrelated sites from the packaged Python requirements after pip installs
// them and before Chaquopy zips the .imy assets.
listOf("Debug", "Release").forEach { cap ->
    val variant = cap.replaceFirstChar { it.lowercase() }
    val trimTask = tasks.register("trim${cap}PythonRequirements") {
        val commonDir = layout.buildDirectory.dir("python/pip/$variant/common").get().asFile
        doLast {
            val extractorDir = File(commonDir, "yt_dlp/extractor")
            if (!extractorDir.isDirectory) return@doLast
            val keepFiles = setOf(
                "__init__.py", "__init__.pyc",
                "common.py", "common.pyc",
                "commonprotocols.py", "commonprotocols.pyc",
                "generic.py", "generic.pyc",
                // Imported eagerly by yt_dlp/__init__.py, YoutubeDL.py and downloader/soop.py.
                "adobepass.py", "adobepass.pyc",
                "openload.py", "openload.pyc",
                "afreecatv.py", "afreecatv.pyc",
                "lazy_extractors.py", "lazy_extractors.pyc",
                "extractors.py", "extractors.pyc"
            )
            extractorDir.listFiles()?.forEach { entry ->
                when {
                    entry.isDirectory && entry.name != "youtube" -> entry.deleteRecursively()
                    entry.isFile && entry.name !in keepFiles -> entry.delete()
                }
            }
        }
    }
    trimTask.configure {
        mustRunAfter("install${cap}PythonRequirements")
    }
    tasks.matching { it.name == "generate${cap}PythonRequirementsAssets" }.configureEach {
        dependsOn(trimTask)
    }
}
