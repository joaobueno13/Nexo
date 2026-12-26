import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.baselineprofile)
}

// A chave fica só no computador do dono; sem ela, o release sai sem assinatura.
val signing = rootProject.file("keystore.properties").takeIf { it.exists() }
    ?.let { file -> Properties().apply { file.inputStream().use(::load) } }

android {
    namespace = "com.joaobueno13.nexo"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.joaobueno13.nexo"
        minSdk = 30
        targetSdk = 37
        versionCode = 11
        versionName = "1.1.0-alfa1"
    }

    signingConfigs {
        if (signing != null) {
            create("release") {
                storeFile = rootProject.file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("password")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("password")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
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

    baselineProfile(project(":medicao"))

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
