plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.humbledroid.chitra.designsystem"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { minSdk = 26 }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.compose.foundation)
    // Material 3 only as plumbing (ripple-free surfaces, text selection, etc.).
    // Every visible component is our own.
    api(libs.compose.material3)
    api(libs.compose.icons.extended)
    debugApi(libs.compose.ui.tooling)
    api(libs.compose.ui.tooling.preview)
}
