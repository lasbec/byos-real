plugins {
    id("com.android.application") version "8.11.1"
    kotlin("android") version "2.2.21"
    kotlin("plugin.compose") version "2.2.21"
    kotlin("plugin.serialization") version "2.2.21"
}

android {
    namespace = "org.byosreal.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.byosreal.app"
        minSdk = 26
        targetSdk = 36
        versionCode = providers.gradleProperty("androidVersionCode").map(String::toInt).getOrElse(1)
        versionName = providers.gradleProperty("androidVersionName").getOrElse("0.1.0")
    }
    sourceSets["main"].java.srcDir("../src/commonMain/kotlin")
    sourceSets["main"].assets.srcDirs("../brand", "../../design/fonts")
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.camera:camera-camera2:1.5.1")
    implementation("androidx.camera:camera-lifecycle:1.5.1")
    implementation("androidx.camera:camera-view:1.5.1")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("io.ktor:ktor-client-okhttp:3.3.3")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.7.1")
}
