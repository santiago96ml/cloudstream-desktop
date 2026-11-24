plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(project(":library-jvm"))
    api(project(":android-stubs"))
    api(project(":storage"))

    implementation(libs.dex.tools)
    implementation(libs.asm)
    implementation(libs.asm.tree)
    implementation(libs.okhttp)
    implementation(libs.okhttp.dnsoverhttps)
    implementation(libs.nicehttp)
    implementation(libs.jsoup)
    implementation(libs.gson)
    implementation(libs.json)
    implementation(libs.jackson.module.kotlin)
    implementation(libs.kotlin.reflect)
    implementation(libs.rhino)
    implementation(libs.bouncycastle)
    implementation(libs.conscrypt.openjdk)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.kotlin.test)
    testImplementation(kotlin("test-junit5"))
    testImplementation(libs.kotlinx.coroutines.test)
}
