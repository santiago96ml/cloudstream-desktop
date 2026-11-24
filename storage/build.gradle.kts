plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    api(libs.sqlite.jdbc)
    api(libs.slf4j.api)

    testImplementation(libs.kotlin.test)
    testImplementation(kotlin("test-junit5"))
}
