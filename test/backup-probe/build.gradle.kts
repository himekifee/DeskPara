plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "ai.deskpara.waterbar.backupprobe"
    compileSdk = 37

    defaultConfig {
        applicationId = "ai.deskpara.waterbar.backupprobe"
        minSdk = 34
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = true
        disable += setOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
        warningsAsErrors = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
}
