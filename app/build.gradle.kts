import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystoreProperties = Properties().apply {
    val propertiesFile = rootProject.file("keystore.properties")
    if (propertiesFile.exists()) {
        propertiesFile.inputStream().use { load(it) }
    }
}

fun signingValue(property: String, envName: String): String? =
    keystoreProperties.getProperty(property)?.takeIf { it.isNotBlank() }
        ?: System.getenv(envName)?.takeIf { it.isNotBlank() }

val releaseKeystoreFile = signingValue("storeFile", "KEYSTORE_FILE")
    ?.let { path -> if (File(path).isAbsolute) file(path) else rootProject.file(path) }

// README is the single source of truth for release notes. Package its release
// sections into the APK so the app can follow every documented release.
val generatedChangelogDir = layout.buildDirectory.dir("generated/assets/changelog")
val generateChangelogAsset = tasks.register("generateChangelogAsset") {
    val readme = rootProject.file("README.md")
    inputs.file(readme)
    outputs.dir(generatedChangelogDir)
    doLast {
        val output = generatedChangelogDir.get().file("changelog.md").asFile
        output.parentFile.mkdirs()
        output.writeText(readme.readText())
    }
}

android {
    namespace = "com.streamhub.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.streamhub.app"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "0.0.1"
        // Aplikasi membawa teksnya sendiri; membatasi locale membuang
        // terjemahan AndroidX yang tidak terpakai.
        resourceConfigurations += listOf("in", "id")
    }

    if (releaseKeystoreFile != null && releaseKeystoreFile.exists()) {
        signingConfigs {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = signingValue("storePassword", "KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
        }
        release {
            // R8 membuang kode Compose/Media3 yang tidak terpakai dan
            // mengecilkan resource. Debug tetap tanpa minify untuk stack trace.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    dependenciesInfo {
        // Metadata dependensi hanya berguna untuk Play Console dan menambah
        // beberapa kilobyte pada APK sideload.
        includeInApk = false
        includeInBundle = false
    }

    // Satu APK per ABI: ponsel tidak ikut membawa Python dan FFmpeg untuk CPU lain.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    packaging {
        // youtubedl-android mengekstrak Python dari folder native library,
        // jadi file .so harus disimpan sebagai library lama yang diekstrak.
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "DebugProbesKt.bin",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

android.sourceSets["main"].assets.srcDir(generatedChangelogDir)
tasks.matching { it.name == "preBuild" || Regex("merge.*Assets").matches(it.name) }
    .configureEach { dependsOn(generateChangelogAsset) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    // Extractor pihak ketiga untuk mengambil URL stream YouTube tanpa iklan.
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
    // Mesin unduhan yt-dlp (runtime Python) dan FFmpeg untuk konversi audio.
    // Job release membangun FFmpeg slim; tanpa file itu (test/lokal) pakai versi penuh.
    val slimFfmpeg = file("libs/ffmpeg-0.18.1-slim16k.aar")
    if (slimFfmpeg.exists()) {
        implementation(files(slimFfmpeg))
    } else {
        implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
    }
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1") {
        exclude(group = "androidx.appcompat", module = "appcompat")
    }
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
    // Bytecode NewPipeExtractor memakai API Java 11+ (String.isBlank,
    // Objects.requireNonNullElse, java.nio) yang perlu didesugar untuk Android 10.
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
}
