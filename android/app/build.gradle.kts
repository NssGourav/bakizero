plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.bakizero.app"
    compileSdk = 37
    defaultConfig {
        applicationId = "dev.bakizero.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        // During development the phone reaches the laptop through `adb reverse tcp:8787 tcp:8787`.
        val server = providers.gradleProperty("bakizero.server").getOrElse("http://127.0.0.1:8787")
        buildConfigField("String", "SERVER", "\"$server\"")
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}

dependencies {
    implementation(project(":ledger"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.coroutines.android)
}
