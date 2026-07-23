plugins {
    `java-library`
    `java-test-fixtures`
    alias(libs.plugins.android.lint)
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

lint {
    abortOnError = true
    disable += setOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
    warningsAsErrors = true
}

dependencies {
    api(project(":core:contracts"))
    implementation(libs.kotlin.coroutines.core)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotest.property)
    testImplementation(libs.kotlin.coroutines.test)
    testImplementation(libs.turbine)
    testRuntimeOnly(libs.junit.platform.launcher)

    testFixturesApi(project(":core:contracts"))
    testFixturesImplementation(libs.kotlin.coroutines.test)
}
