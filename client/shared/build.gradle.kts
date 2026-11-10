import java.util.Properties
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }
    
    js {
        browser()
        binaries.executable()
    }
    
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
        binaries.executable()
    }
    
    android {
       namespace = "com.fieldos.shared"
       compileSdk = libs.versions.android.compileSdk.get().toInt()
       minSdk = libs.versions.android.minSdk.get().toInt()
    
       compilerOptions {
           jvmTarget = JvmTarget.JVM_11
       }
       androidResources {
           enable = true
       }
       withHostTest {
           isIncludeAndroidResources = true
       }
       withDeviceTestBuilder {
           sourceSetTreeName = "test"
       }.configure {
           instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
       }
    }
    
    sourceSets {
        androidMain.dependencies {
            implementation(project.dependencies.platform(libs.firebase.bom))
            implementation(libs.firebase.auth)
            implementation(libs.firebase.messaging)
            implementation(libs.kotlinx.coroutines.playServices)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.koin.android)
            implementation(libs.play.services.location)
            implementation(libs.play.services.code.scanner)
            implementation(libs.maplibre.android)
            implementation(libs.androidx.activity.compose)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.compose.uiTooling)
        }
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.compose.ui.backhandler)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.navigation.compose)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.contentNegotiation)
            implementation(libs.ktor.serialization.json)
            implementation(libs.koin.core)
            implementation(libs.koin.compose)
            implementation(libs.koin.compose.viewmodel)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        webMain.dependencies {
            implementation(libs.ktor.client.js)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
        jsMain.dependencies {
            implementation(libs.wrappers.browser)
        }
    }
}

// Client config (Firebase public identifiers, API base URL) from the untracked client/firebase.properties.
val clientConfigValues: Map<String, String> = Properties().apply {
    rootProject.file("firebase.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}.entries.associate { it.key.toString() to it.value.toString() }

val generateClientConfig by tasks.registering {
    val outDir = layout.buildDirectory.dir("generated/clientConfig/kotlin")
    val values = clientConfigValues
    inputs.properties(values)
    outputs.dir(outDir)
    doLast {
        fun v(key: String) = (values[key] ?: "").replace("\\", "\\\\").replace("\"", "\\\"")
        val file = outDir.get().file("com/fieldos/core/config/ClientConfig.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            |// Generated from client/firebase.properties. Do not edit.
            |package com.fieldos.core.config
            |
            |object ClientConfig {
            |    const val FIREBASE_PROJECT_ID = "${v("firebase.projectId")}"
            |    const val FIREBASE_WEB_API_KEY = "${v("firebase.web.apiKey")}"
            |    const val FIREBASE_WEB_APP_ID = "${v("firebase.web.appId")}"
            |    const val FIREBASE_ANDROID_API_KEY = "${v("firebase.android.apiKey")}"
            |    const val FIREBASE_ANDROID_APP_ID = "${v("firebase.android.appId")}"
            |    const val FIREBASE_SENDER_ID = "${v("firebase.senderId")}"
            |    const val API_BASE_URL = "${v("api.baseUrl")}"
            |    /** host:port of the Firebase Auth emulator for local tests; empty = real Firebase Auth. */
            |    const val AUTH_EMULATOR = "${v("firebase.authEmulator")}"
            |}
            |""".trimMargin(),
        )
    }
}
kotlin.sourceSets.commonMain { kotlin.srcDir(generateClientConfig) }

dependencies {
    androidRuntimeClasspath(libs.compose.uiTooling)
}