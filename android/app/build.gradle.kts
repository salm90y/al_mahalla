import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.almahala.netplay"
    compileSdk = 34

    // Auto-detect installed NDK on the environment (e.g. GitHub Actions runner or local SDK)
    val sdkDir = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT") ?: ""
    val ndkDir = File(sdkDir, "ndk")
    val detectedNdk = if (ndkDir.exists()) {
        ndkDir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.map { it.name }?.sortedDescending()?.firstOrNull()
    } else null
    if (detectedNdk != null) {
        ndkVersion = detectedNdk
    }

    defaultConfig {
        applicationId = "com.almahala.netplay"
        minSdk = 21
        targetSdk = 34
        val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
        versionCode = 16 + ciRunNumber
        versionName = "1.6.$ciRunNumber"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17 -Oz -fvisibility=hidden -fdata-sections -ffunction-sections -fexceptions -frtti"
                arguments += "-DANDROID_STL=c++_shared"
            }
        }
    }

    flavorDimensions += "device"
    productFlavors {
        create("modern") {
            dimension = "device"
            minSdk = 26
            externalNativeBuild {
                cmake {
                    abiFilters += listOf("arm64-v8a")
                }
            }
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
        }
        create("legacy") {
            dimension = "device"
            minSdk = 21
            multiDexEnabled = true
            versionNameSuffix = "-legacy"
            externalNativeBuild {
                cmake {
                    abiFilters += listOf("armeabi-v7a")
                }
            }
            ndk {
                abiFilters += listOf("armeabi-v7a")
            }
        }
    }

    signingConfigs {
        val defaultKeystoreFile = file("almahala-release.keystore")
        val envKsPath = System.getenv("KEYSTORE_FILE")
            ?: (project.findProperty("KEYSTORE_FILE") as? String)
        val envKsFile = if (!envKsPath.isNullOrBlank()) file(envKsPath) else null
        val useEnvKeystore = envKsFile != null && envKsFile.exists()

        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
            if (useEnvKeystore && envKsFile != null) {
                storeFile = envKsFile
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                    ?: (project.findProperty("KEYSTORE_PASSWORD") as? String) ?: ""
                keyAlias = System.getenv("KEY_ALIAS")
                    ?: (project.findProperty("KEY_ALIAS") as? String) ?: ""
                keyPassword = System.getenv("KEY_PASSWORD")
                    ?: (project.findProperty("KEY_PASSWORD") as? String) ?: ""
            } else if (defaultKeystoreFile.exists()) {
                storeFile = defaultKeystoreFile
                storeType = "PKCS12"
                storePassword = "AlMahallaRelease2026!"
                keyAlias = "almahala"
                keyPassword = "AlMahallaRelease2026!"
            }
        }
        create("release") {
            enableV1Signing = true
            enableV2Signing = true
            if (useEnvKeystore && envKsFile != null) {
                storeFile = envKsFile
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                    ?: (project.findProperty("KEYSTORE_PASSWORD") as? String) ?: ""
                keyAlias = System.getenv("KEY_ALIAS")
                    ?: (project.findProperty("KEY_ALIAS") as? String) ?: ""
                keyPassword = System.getenv("KEY_PASSWORD")
                    ?: (project.findProperty("KEY_PASSWORD") as? String) ?: ""
            } else if (defaultKeystoreFile.exists()) {
                storeFile = defaultKeystoreFile
                storeType = "PKCS12"
                storePassword = "AlMahallaRelease2026!"
                keyAlias = "almahala"
                keyPassword = "AlMahallaRelease2026!"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            val releaseSigning = signingConfigs.findByName("release")
            signingConfig = if (releaseSigning?.storeFile?.exists() == true) {
                releaseSigning
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            ndk {
                debugSymbolLevel = "NONE"
            }
        }
        debug {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            ndk {
                debugSymbolLevel = "NONE"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api"
        )
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/*.version",
                "/META-INF/*.md",
                "/META-INF/NOTICE*",
                "/META-INF/LICENSE*",
                "**/*.proto",
                "**/*.bin",
                "**/attach_hotspot_windows.dll",
                "META-INF/INDEX.LIST",
                "META-INF/DEPENDENCIES"
            )
        }
        jniLibs {
            excludes += listOf(
                "lib/armeabi/**",
                "lib/mips/**",
                "lib/mips64/**",
                "lib/x86/**",
                "lib/x86_64/**"
            )
            pickFirsts += listOf("**/libc++_shared.so")
            useLegacyPackaging = true
            keepDebugSymbols.clear()
        }
    }

    buildFeatures { 
        viewBinding = true 
        compose = true
    }
    
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.8" // Make sure this matches the Kotlin version
    }

    bundle {
        abi {
            enableSplit = true
        }
        density {
            enableSplit = true
        }
        language {
            enableSplit = true
        }
    }
}

// Cores and BIOS are downloaded on-demand by CoreManager inside the app


dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Agora RTC Voice & Video Calling Engine (modular core + AINS + video encoder to save ~20MB APK size)
    implementation("io.agora.rtc:full-rtc-basic:4.6.4")
    implementation("io.agora.rtc:ains:4.6.4")
    implementation("io.agora.rtc:full-video-codec-enc:4.6.4")
    // Media3 ExoPlayer + HLS + OkHttp data source for reliable M3U / IPTV video + audio decoding
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.3.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.3.1")
    // WebView ProxyController support (minSdk 21 safe with WebViewFeature check)
    implementation("androidx.webkit:webkit:1.10.0")
    
    // Compose
    val composeBom = platform("androidx.compose:compose-bom:2024.02.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.navigation:navigation-compose:2.7.7")
    implementation("io.coil-kt:coil-compose:2.6.0")
    // Pure-Java QR code generation & decoding (works on both modern arm64 and legacy Galaxy J6 arm32)
    implementation("com.google.zxing:core:3.5.3")
}
