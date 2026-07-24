plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "ai.deskpara.waterbar"
    compileSdk = 37

    defaultConfig {
        applicationId = "ai.deskpara.waterbar"
        minSdk = 34
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isDebuggable = false
            isMinifyEnabled = false
            ndk {
                abiFilters += "arm64-v8a"
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += setOf(
            "/META-INF/AL2.0",
            "/META-INF/LGPL2.1",
            "/META-INF/LICENSE.md",
            "/META-INF/LICENSE-notice.md",
        )
    }

    testFixtures {
        enable = true
    }

    sourceSets.getByName("test").resources.directories.add("src/main/assets")
    sourceSets.getByName("main").assets.directories.add(
        rootProject.file("docs/protocols/service-v1/provisional-schema-snapshot").absolutePath,
    )
    sourceSets.getByName("main").assets.directories.addAll(
        listOf(
            rootProject.layout.buildDirectory.dir("generated/production-assets").get().asFile.absolutePath,
            rootProject.layout.buildDirectory.dir("generated/production-audio").get().asFile.absolutePath,
        ),
    )

    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
        }
        managedDevices {
            localDevices {
                create("pixel2Api34") {
                    device = "Pixel 2"
                    sdkVersion = 34
                    systemImageSource = "aosp"
                    require64Bit = true
                }
                create("pixel2Api37") {
                    device = "Pixel 2"
                    sdkVersion = 37
                    systemImageSource = "aosp"
                    require64Bit = true
                }
            }
        }
    }

    lint {
        abortOnError = true
        checkDependencies = true
        checkReleaseBuilds = true
        disable += setOf(
            "AndroidGradlePluginVersion",
            "ChromeOsAbiSupport",
            "DiscouragedApi",
            "GradleDependency",
            "NewerVersionAvailable",
        )
        warningsAsErrors = true
    }
}

tasks.named("preBuild") {
    dependsOn(rootProject.tasks.named("verifyProductionAssets"), rootProject.tasks.named("verifyProductionAudio"))
}

dependencies {
    implementation(project(":core:domain"))
    implementation(project(":core:contracts"))
    implementation(project(":core:storage"))
    implementation(project(":core:gateway"))
    implementation(project(":feature:stage"))
    implementation(project(":feature:conversation"))
    implementation(project(":hardware:dock"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotlin.coroutines.test)
    testImplementation(libs.turbine)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(testFixtures(project(":core:domain")))
    testImplementation(testFixtures(project(":core:contracts")))

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.espresso.core)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testFixturesImplementation(libs.junit.jupiter)
    testFixturesImplementation(libs.kotlin.coroutines.test)
}
