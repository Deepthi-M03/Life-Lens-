plugins {
    alias(libs.plugins.android.library)
}

// Parent authentication: PIN hashing, recovery codes, attempt limiting, sessions.
// No DI framework here (wired in :app), so the security logic is testable on the plain JVM.
android {
    namespace = "com.lifelens.core.security"
    compileSdk = 36

    defaultConfig {
        minSdk = 29
        // Keystore behaviour can only be tested on a real Android runtime. The test APK is
        // com.lifelens.core.security.test, separate from (and harmless to) the Device Owner app.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core:common"))

    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
