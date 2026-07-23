plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
}

android {
    namespace = "ai.deskpara.waterbar.conversation"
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
    implementation(project(":core:gateway"))
    implementation(project(":core:storage"))
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.video)
    implementation(libs.androidx.camera.view)
    implementation(libs.hilt.android)
    implementation(libs.kotlin.coroutines.android)
    implementation(libs.sherpa.onnx)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotest.property)
    testImplementation(libs.kotlin.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(testFixtures(project(":core:domain")))
    testImplementation(testFixtures(project(":core:contracts")))
    testImplementation(testFixtures(project(":core:gateway")))
    testImplementation(testFixtures(project(":core:storage")))
    testRuntimeOnly(libs.junit.platform.launcher)

    testFixturesImplementation(libs.kotlin.coroutines.test)
}
