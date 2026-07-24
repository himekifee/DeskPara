plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "ai.deskpara.waterbar.gateway"
    compileSdk = 37
    defaultConfig { minSdk = 34 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testFixtures { enable = true }
    testOptions.unitTests {
        isReturnDefaultValues = true
        all { it.useJUnitPlatform() }
    }
    lint {
        abortOnError = true
        disable += setOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
        warningsAsErrors = true
    }
}

configurations.matching { it.name.startsWith("debugUnitTest") }.configureEach {
    exclude(group = "com.squareup.okhttp3", module = "okhttp-android")
}

dependencies {
    api(project(":core:contracts"))
    implementation(project(":core:domain"))
    implementation(libs.hilt.android)
    implementation(libs.jcs)
    implementation(libs.kotlin.coroutines.android)
    implementation(libs.kotlin.serialization.json)
    implementation(libs.okhttp)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotlin.coroutines.test)
    testImplementation(libs.mock.web.server)
    testImplementation(libs.okhttp.jvm)
    testImplementation(testFixtures(project(":core:contracts")))
    testRuntimeOnly(libs.junit.platform.launcher)

    testFixturesImplementation(libs.kotlin.coroutines.test)
    testFixturesImplementation(libs.mock.web.server)
}
