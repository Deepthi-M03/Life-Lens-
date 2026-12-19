plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.lifelens.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.lifelens.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing comes only from environment variables, never from a file in the repository.
    // Without LIFELENS_RELEASE_KEYSTORE the release build is unsigned (this is how CI builds it).
    // A Device Owner app can only ever be updated with the same key: see docs/Provisioning.md.
    val releaseKeystore = providers.environmentVariable("LIFELENS_RELEASE_KEYSTORE").orNull
    if (releaseKeystore != null) {
        fun required(name: String): String =
            providers.environmentVariable(name).orNull
                ?: error("LIFELENS_RELEASE_KEYSTORE is set but $name is not")
        signingConfigs {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = required("LIFELENS_RELEASE_KEYSTORE_PASSWORD")
                keyAlias = required("LIFELENS_RELEASE_KEY_ALIAS")
                keyPassword = required("LIFELENS_RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        // Device hardening (no safe mode, no debugging, ...) is release-only: it would get in the
        // way of development, and debug builds are testOnly anyway. Recovery lifts it in any build.
        debug {
            buildConfigField("boolean", "HARDENING_AVAILABLE", "false")
        }
        release {
            buildConfigField("boolean", "HARDENING_AVAILABLE", "true")
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseKeystore != null) signingConfig = signingConfigs.getByName("release")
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
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:database"))
    implementation(project(":core:security"))
    implementation(project(":device:policy"))
    implementation(project(":device:inventory"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
