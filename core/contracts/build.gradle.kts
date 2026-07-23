plugins {
    `java-library`
    `java-test-fixtures`
    alias(libs.plugins.android.lint)
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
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
    api(libs.kotlin.serialization.json)
    implementation(libs.jcs)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotest.property)
    testRuntimeOnly(libs.junit.platform.launcher)

    testFixturesApi(libs.kotlin.serialization.json)
    testFixturesImplementation(libs.junit.jupiter)
}

tasks.register<Exec>("validateSchemas") {
    group = "verification"
    commandLine(
        "bash",
        rootProject.layout.projectDirectory.file("scripts/qa/downstream-gate.sh").asFile.absolutePath,
        "todo-2",
        "schema-validation",
    )
}
