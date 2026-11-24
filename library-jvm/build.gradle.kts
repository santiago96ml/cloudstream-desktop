import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

val upstreamLib = rootProject.file("upstream/cloudstream/library/src")

kotlin {
    jvm()

    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    sourceSets {
        all {
            languageSettings {
                optIn("com.lagradost.cloudstream3.InternalAPI")
                optIn("com.lagradost.cloudstream3.Prerelease")
                optIn("kotlin.uuid.ExperimentalUuidApi")
            }
        }

        commonMain {
            kotlin.srcDir(upstreamLib.resolve("commonMain/kotlin"))
            dependencies {
                api(libs.annotation)
                api(libs.jackson.module.kotlin)
                api(libs.jsoup)
                api(libs.kotlinx.atomicfu)
                api(libs.kotlinx.coroutines.core)
                api(libs.kotlinx.datetime)
                api(libs.kotlinx.io.core)
                api(libs.kotlinx.serialization.json)
                api(libs.ksoup)
                api(libs.ktor.http)
                api(libs.nicehttp)
                api(libs.rhino)
                api(libs.cryptography.core)
                api(libs.cryptography.provider.optimal)
            }
        }

        val jvmCommonMain by creating {
            dependsOn(commonMain.get())
            kotlin.srcDir(upstreamLib.resolve("jvmCommonMain/kotlin"))
            dependencies {
                api(libs.kotlin.reflect)
                api(libs.newpipeextractor)
            }
        }

        jvmMain {
            dependsOn(jvmCommonMain)
            kotlin.srcDir(upstreamLib.resolve("jvmMain/kotlin"))
            kotlin.exclude("**/WebViewResolver.jvm.kt")
            kotlin.exclude("**/ContextHelper.jvm.kt")
            dependencies {
                api(libs.okhttp)
            }
        }
    }
}

tasks.withType<KotlinJvmCompile>().configureEach {
    doFirst {
        check(upstreamLib.exists()) {
            "Falta el submodulo upstream/cloudstream en '${upstreamLib.absolutePath}'. Ejecuta: git submodule update --init --recursive"
        }
    }
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}
