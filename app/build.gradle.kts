plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val baseVersionCode = 39

val prepareLegalAssets by tasks.registering(Sync::class) {
    from(rootProject.file("LICENSE")) {
        rename { "GPL-3.0-only.txt" }
    }
    from(rootProject.file("THIRD_PARTY_NOTICES.md"))
    into(layout.buildDirectory.dir("generated/legalAssets/legal"))

    // Git may materialize tracked text with CRLF on Windows. Package one
    // canonical representation so the unsigned APK does not depend on the
    // checkout platform's line-ending policy.
    doLast {
        destinationDir.walkTopDown()
            .filter { file -> file.isFile }
            .forEach { file ->
                val normalized = file.readText(Charsets.UTF_8)
                    .replace("\r\n", "\n")
                    .replace('\r', '\n')
                file.writeText(normalized, Charsets.UTF_8)
            }
    }
}

android {
    namespace = "io.github.r0x4nk.nexnote"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "io.github.r0x4nk.nexnote"
        minSdk = 29
        targetSdk = 36
        versionCode = baseVersionCode
        versionName = "1.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }

        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        // targetSdk is pinned to the documented SDK 36.1; newer platforms are
        // not adopted until they are built and validated end to end.
        disable += "OldTargetApi"
        // Dependency versions are pinned and checksum-verified for F-Droid
        // reproducible builds; update notices are handled deliberately.
        disable += "GradleDependency"
    }
    sourceSets {
        getByName("main").assets.directories.add("$projectDir/build/generated/legalAssets")
        getByName("androidTest").assets.directories.add("$projectDir/schemas")
    }
}

tasks.named("preBuild").configure {
    dependsOn(prepareLegalAssets)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencyLocking {
    lockAllConfigurations()
}

dependencies {
    implementation(libs.tink)
    implementation(libs.latex.renderer) {
        // Use the app’s AndroidX Compose stack and coroutine version.
        exclude(group = "org.jetbrains.kotlinx")
        exclude(group = "org.jetbrains.compose.material3")
        exclude(group = "org.jetbrains.compose.ui")
        exclude(group = "org.jetbrains.compose.foundation")
        exclude(group = "org.jetbrains.compose.runtime")
    }
    implementation(libs.latex.fonts) { isTransitive = false }
    implementation(libs.material.color.utilities)

    // Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    // Compose BOM controls versions for all Compose libraries.
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)

    // Navigation Compose
    implementation(libs.androidx.navigation.compose)

    // Lifecycle Compose
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // DataStore
    implementation(libs.androidx.datastore.preferences)

    // ExifInterface — EXIF orientation correction for imported images
    implementation(libs.androidx.exifinterface)

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // Test
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
