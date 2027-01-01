import java.util.zip.GZIPInputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val includeFaModel = (findProperty("goftar.includeFaModel") as String?)?.toBoolean() ?: false
val prebuiltJni = (findProperty("goftar.prebuiltJni") as String?)?.toBoolean() ?: false
val nativeOut = rootProject.file("native/out")
val modelsDir = rootProject.file("models")
val generatedAssets = layout.buildDirectory.dir("generated/goftarModels")

android {
    namespace = "app.goftar"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "app.goftar"
        minSdk = 29
        targetSdk = 36
        versionCode = 6
        versionName = "1.0.5"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        if (!prebuiltJni) {
            externalNativeBuild {
                cmake {
                    arguments += listOf("-DGOFTAR_NATIVE_OUT=${nativeOut.absolutePath}", "-DANDROID_STL=none")
                }
            }
        }
    }

    if (!prebuiltJni) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    val releaseKeystore = System.getenv("GOFTAR_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("GOFTAR_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("GOFTAR_KEY_ALIAS")
                keyPassword = System.getenv("GOFTAR_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without GOFTAR_KEYSTORE the release APK is signed with the debug key so it installs directly.
            signingConfig = signingConfigs.getByName(if (releaseKeystore != null) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    // Models must be stored uncompressed in the APK (they are copied to filesDir on first run and read from disk).
    androidResources { noCompress += listOf("tzf", "onnx", "tpar") }

    sourceSets["main"].assets.srcDir(generatedAssets)

    packaging {
        jniLibs { useLegacyPackaging = false }
    }

    testOptions { unitTests.isReturnDefaultValues = true }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.09.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.room:room-runtime:2.8.1")
    implementation("androidx.room:room-ktx:2.8.1")
    ksp("androidx.room:room-compiler:2.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}

// Gunzips the models/ .gz files into generated assets (assets/models/...), so no .gz file is ever packaged.
val unpackModels = tasks.register("unpackModels") {
    val names = buildList {
        add("en-fa.tzf"); add("silero_vad.onnx"); add("tinypar.tpar")
        if (includeFaModel) add("fa.tzf")
    }
    inputs.files(names.map { File(modelsDir, "$it.gz") })
    outputs.dir(generatedAssets)
    doLast {
        val outDir = generatedAssets.get().dir("models").asFile
        outDir.deleteRecursively()
        outDir.mkdirs()
        for (n in names) {
            val gz = File(modelsDir, "$n.gz")
            if (!gz.exists()) throw GradleException("Missing $gz. Run native/build-tinyasr.sh (it copies the models).")
            GZIPInputStream(gz.inputStream().buffered()).use { input -> File(outDir, n).outputStream().use { input.copyTo(it, 1 shl 16) } }
            logger.lifecycle("unpacked $n (${File(outDir, n).length() / 1024} KiB)")
        }
    }
}
afterEvaluate { tasks.named("preBuild") { dependsOn(unpackModels) } }


