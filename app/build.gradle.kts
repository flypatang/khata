plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "io.github.flypatang.khata"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.flypatang.khata"
        minSdk = 26
        targetSdk = 36
        // The release version lives in gradle.properties; the release workflow checks the tag against it.
        versionCode = providers.gradleProperty("khata.versionCode").get().toInt()
        versionName = providers.gradleProperty("khata.versionName").get()
    }

    // The release key never lives in the repository. Signing is configured only when the
    // environment names a keystore; without it `assembleRelease` produces an unsigned APK.
    val keystorePath = providers.environmentVariable("KHATA_KEYSTORE").orNull
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = providers.environmentVariable("KHATA_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("KHATA_KEY_ALIAS").orElse("khata").get()
                keyPassword = providers.environmentVariable("KHATA_KEY_PASSWORD")
                    .orElse(providers.environmentVariable("KHATA_KEYSTORE_PASSWORD")).get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // No Google dependency metadata blob in the APK: nothing to phone home about.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.navigation.compose)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.work.runtime)
    implementation(libs.datastore.preferences)
    implementation(libs.biometric)
    implementation(libs.core.ktx)
    implementation(libs.documentfile)
    testImplementation(libs.junit)
}
