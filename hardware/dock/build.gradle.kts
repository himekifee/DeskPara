plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
}

android {
    namespace = "ai.deskpara.waterbar.dock"
    compileSdk = 37
    defaultConfig { minSdk = 34 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testFixtures { enable = true }
    testOptions.unitTests.all { it.useJUnitPlatform() }
    lint {
        abortOnError = true
        disable += setOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
        warningsAsErrors = true
    }
}

dependencies {
    api(project(":core:domain"))
    api(project(":core:contracts"))
    implementation(libs.hilt.android)
    implementation(libs.kotlin.coroutines.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotest.property)
    testImplementation(libs.kotlin.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(testFixtures(project(":core:domain")))
    testRuntimeOnly(libs.junit.platform.launcher)

    testFixturesImplementation(libs.kotlin.coroutines.test)
}
