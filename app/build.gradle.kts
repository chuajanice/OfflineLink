plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.offlinelink.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.offlinelink.app"
        minSdk = 31
        targetSdk = 35
        versionCode = 9
        versionName = "0.8.0"
        manifestPlaceholders["appLabel"] = "OfflineLink"
    }

    if (providers.gradleProperty("offlineLinkAudioTest").isPresent) {
        buildTypes.getByName("debug") {
            applicationIdSuffix = ".audiotest"
            manifestPlaceholders["appLabel"] = "OfflineLink Audio Test"
        }
    } else if (providers.gradleProperty("offlineLinkRedesignTest").isPresent) {
        buildTypes.getByName("debug") {
            applicationIdSuffix = ".redesigntest"
            manifestPlaceholders["appLabel"] = "OfflineLink Redesign"
        }
    } else if (providers.gradleProperty("offlineLinkRelayTest").isPresent) {
        buildTypes.getByName("debug") {
            applicationIdSuffix = ".relaytest"
            manifestPlaceholders["appLabel"] = "OfflineLink Relay"
        }
    } else if (providers.gradleProperty("offlineLinkBackgroundTest").isPresent) {
        buildTypes.getByName("debug") {
            applicationIdSuffix = ".backgroundtest"
            manifestPlaceholders["appLabel"] = "OfflineLink Background"
        }
    } else if (providers.gradleProperty("offlineLinkBluetoothTest").isPresent) {
        buildTypes.getByName("debug") {
            applicationIdSuffix = ".bluetoothtest"
            manifestPlaceholders["appLabel"] = "OfflineLink Bluetooth"
        }
    } else if (providers.gradleProperty("offlineLinkVoiceTest").isPresent) {
        buildTypes.getByName("debug") {
            applicationIdSuffix = ".voicetest"
            manifestPlaceholders["appLabel"] = "OfflineLink Voice Test"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions.jvmTarget = "17"
    buildFeatures.compose = true
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    testImplementation("junit:junit:4.13.2")
}
