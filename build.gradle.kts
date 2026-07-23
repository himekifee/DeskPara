plugins {
    base
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.lint) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}

subprojects {
    dependencyLocking {
        lockAllConfigurations()
    }
}

tasks.register("jvmTest") {
    group = "verification"
    description = "Runs every test in the pure JVM domain and contracts modules."
    dependsOn(":core:domain:test", ":core:contracts:test")
}

fun registerQaTask(name: String, script: String, vararg arguments: String) =
    tasks.register<Exec>(name) {
        group = "verification"
        commandLine("bash", layout.projectDirectory.file(script).asFile.absolutePath, *arguments)
    }

val foundationContract = registerQaTask(
    "foundationContract",
    "scripts/qa/foundation-contract.sh",
)
val verifyPinnedTools = registerQaTask(
    "verifyPinnedTools",
    "scripts/qa/verify-tools-lock.sh",
)
val verifyModuleGraph = registerQaTask(
    "verifyModuleGraph",
    "scripts/qa/verify-module-graph.sh",
)
val verifyProductionAssets = registerQaTask(
    "verifyProductionAssets",
    "scripts/qa/external-gate.sh",
    "production-assets",
)
val verifyProductionAudio = registerQaTask(
    "verifyProductionAudio",
    "scripts/qa/external-gate.sh",
    "production-audio",
)
val verifyHotwordModel = registerQaTask(
    "verifyHotwordModel",
    "scripts/qa/external-gate.sh",
    "hotword-model",
)
val verifyQualifiedEars = registerQaTask(
    "verifyQualifiedEars",
    "scripts/qa/external-gate.sh",
    "qualified-legacy-ears",
)
val verifyDirectionHardware = registerQaTask(
    "verifyDirectionHardware",
    "scripts/qa/external-gate.sh",
    "direction-hardware",
)
val licenseCheck = registerQaTask(
    "licenseCheck",
    "scripts/qa/dependency-policy.sh",
    "licenses",
)
val generateSbom = registerQaTask(
    "generateSbom",
    "scripts/qa/dependency-policy.sh",
    "sbom",
)
val validateEvidence = registerQaTask(
    "validateEvidence",
    "scripts/qa/evidence.sh",
    "validate",
)
val sealEvidence = registerQaTask(
    "sealEvidence",
    "scripts/qa/evidence.sh",
    "seal",
)
val verifyReleasePolicy = registerQaTask(
    "verifyReleasePolicy",
    "scripts/qa/release-gates.sh",
    "--source-only",
)

registerQaTask("backupPolicyApi34", "scripts/qa/backup-policy.sh", "34")
    .configure { dependsOn(":test:backup-probe:assembleDebug") }
registerQaTask("backupPolicyApi37", "scripts/qa/backup-policy.sh", "37")
    .configure { dependsOn(":test:backup-probe:assembleDebug") }

tasks.register<Exec>("buildQaCandidate") {
    group = "build"
    description = "Preserves the unsigned release APK and signs a disposable QA copy."
    dependsOn(":app:assembleRelease")
    commandLine(
        "bash",
        layout.projectDirectory.file("scripts/qa/build-qa-candidate.sh").asFile.absolutePath,
        layout.projectDirectory.file("app/build/outputs/apk/release/app-release-unsigned.apk").asFile.absolutePath,
        layout.buildDirectory.dir("qa-candidate").get().asFile.absolutePath,
    )
}

tasks.register("buildFoundation") {
    group = "verification"
    dependsOn(
        foundationContract,
        verifyPinnedTools,
        verifyModuleGraph,
        licenseCheck,
        generateSbom,
    )
}

tasks.named("check") {
    dependsOn(foundationContract, verifyPinnedTools, verifyModuleGraph)
}

tasks.register("buildQaHooks") {
    group = "verification"
    description = "Lists all prewired external and release gates without elevating blocked tiers."
    dependsOn(
        verifyProductionAssets,
        verifyProductionAudio,
        verifyHotwordModel,
        verifyQualifiedEars,
        verifyDirectionHardware,
        validateEvidence,
        sealEvidence,
        verifyReleasePolicy,
    )
}
