import org.gradle.api.DefaultTask
import org.gradle.api.provider.Property
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
}

abstract class PrepareHotwordAssets : DefaultTask() {
    @get:Inject
    abstract val fileSystemOperations: FileSystemOperations

    @get:Input
    @get:Optional
    abstract val sourcePath: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun prepare() {
        fileSystemOperations.sync {
            sourcePath.orNull?.let { from(it) }
            into(outputDirectory.dir("hotword"))
        }
    }
}

val hotwordModelDir = providers.gradleProperty("hotwordModelDir")
val requireHotwordModel = providers.gradleProperty("requireHotwordModel")
    .map(String::toBooleanStrict)
    .orElse(false)
val generatedHotwordAssets = layout.buildDirectory.dir("generated/hotword-assets")

val verifyInjectedHotwordModel = tasks.register<Exec>("verifyInjectedHotwordModel") {
    group = "verification"
    doFirst {
        commandLine(
            "bash",
            rootProject.layout.projectDirectory.file("scripts/qa/hotword-model-gate.sh").asFile.absolutePath,
            hotwordModelDir.orNull.orEmpty(),
            requireHotwordModel.get().toString(),
        )
    }
}

val prepareHotwordAssets = tasks.register<PrepareHotwordAssets>("prepareHotwordAssets") {
    dependsOn(verifyInjectedHotwordModel)
    sourcePath.set(hotwordModelDir)
    outputDirectory.set(generatedHotwordAssets)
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

androidComponents {
    onVariants(selector().all()) { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(
            prepareHotwordAssets,
            PrepareHotwordAssets::outputDirectory,
        )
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
