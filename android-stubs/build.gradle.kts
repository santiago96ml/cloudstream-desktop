plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    implementation(project(":library-jvm"))
    implementation(project(":storage"))

    api(libs.annotation)
    api(libs.okhttp)
    api(libs.nicehttp)
    api(libs.jsoup)
    api(libs.gson)
    api(libs.json)
    api(libs.jackson.module.kotlin)
    api(libs.kotlinx.coroutines.core)

    testImplementation(libs.kotlin.test)
    testImplementation(kotlin("test-junit5"))
}
