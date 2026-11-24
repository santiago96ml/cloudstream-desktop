import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    implementation(project(":library-jvm"))
    implementation(project(":android-stubs"))
    implementation(project(":storage"))
    implementation(project(":plugin-runtime"))
    implementation(project(":player"))

    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.runtime)
    implementation(libs.compose.ui)
    implementation(compose.desktop.currentOs) {
        exclude(group = "org.jetbrains.compose.material", module = "material")
    }

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.svg)

    implementation(libs.slf4j.api)
    runtimeOnly(libs.slf4j.nop)

    testImplementation(libs.kotlin.test)
    testImplementation(kotlin("test-junit5"))
}

tasks.withType<JavaExec> {
    dependsOn(":ensureNativeRuntime")
    workingDir = rootProject.projectDir
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

tasks.withType<Test>().configureEach {
    dependsOn(":ensureNativeRuntime")
}

val prepareNativeRuntime by tasks.registering(Copy::class) {
    dependsOn(":ensureNativeRuntime")
    from(rootProject.file("runtime/libmpv-2.dll"))
    into(layout.buildDirectory.dir("generated-app-resources/windows"))
}

compose.desktop {
    application {
        mainClass = "com.lagradost.desktop.app.MainKt"
        jvmArgs += listOf("--enable-native-access=ALL-UNNAMED", "-Xmx2g")
        nativeDistributions {
            targetFormats(TargetFormat.Exe)
            packageName = "CloudStreamDesktop"
            packageVersion = "1.0.0"
            description = "CloudStream Desktop Nativo para Windows"
            vendor = "CloudStream Desktop"
            includeAllModules = true
            appResourcesRootDir.set(layout.buildDirectory.dir("generated-app-resources"))
            windows {
                menuGroup = "CloudStream Desktop"
                shortcut = true
                console = false
                iconFile.set(project.file("packaging/icon-windows.ico"))
            }
        }
    }
}

tasks.matching {
    it.name.contains("prepareAppResources", ignoreCase = true) ||
        it.name == "createDistributable" ||
        it.name == "createReleaseDistributable"
}.configureEach {
    dependsOn(prepareNativeRuntime)
}
