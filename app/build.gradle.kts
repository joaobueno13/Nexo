plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.joaobueno13.nexo"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.joaobueno13.nexo"
        minSdk = 30
        targetSdk = 37
        versionCode = 7
        versionName = "0.7.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
    }
}

androidComponents {
    // O APK de teste é enviado pelo chat, que aceita até 30 MB.
    onVariants(selector().withBuildType("debug")) { it.packaging.dex.useLegacyPackaging.set(true) }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.zip4j)
    implementation(libs.commons.compress)
    implementation(libs.xz)
    implementation(libs.junrar)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
