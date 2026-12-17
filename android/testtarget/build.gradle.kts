// A deliberately trivial app whose only job is to be suspended and unsuspended by the
// Device Owner instrumented tests. Never shipped.
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.lifelens.testtarget"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.lifelens.testtarget"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
