import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
}

val mpvDllFile = layout.projectDirectory.file("runtime/libmpv-2.dll").asFile
val mpvExpectedSha256 = "88504ee5560942a955405e99dfb5971368e4cf851321f36565bf2a667271db1b"
val mpvReleaseUrl = "https://github.com/santiago96ml/cloudstream-desktop/releases/download/v1.0.0/libmpv-2.dll"

tasks.register("ensureNativeRuntime") {
    group = "setup"
    description = "Downloads runtime/libmpv-2.dll with SHA-256 verification when missing."
    outputs.file(mpvDllFile)
    onlyIf { !mpvDllFile.exists() || mpvDllFile.length() == 0L }
    doLast {
        mpvDllFile.parentFile.mkdirs()
        val tmp = mpvDllFile.resolveSibling("libmpv-2.dll.download")
        println("Downloading libmpv-2.dll from $mpvReleaseUrl ...")
        val client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.ALWAYS)
            .build()
        val req = HttpRequest.newBuilder(URI(mpvReleaseUrl)).GET().build()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofFile(tmp.toPath()))
        if (resp.statusCode() !in 200..299) {
            tmp.delete()
            error("HTTP ${resp.statusCode()} downloading libmpv-2.dll from $mpvReleaseUrl")
        }
        val digest = MessageDigest.getInstance("SHA-256")
        tmp.inputStream().use { input ->
            val buf = ByteArray(65536)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actualSha256.equals(mpvExpectedSha256, ignoreCase = true)) {
            tmp.delete()
            error("SHA-256 mismatch for libmpv-2.dll: expected $mpvExpectedSha256, got $actualSha256")
        }
        if (mpvDllFile.exists()) mpvDllFile.delete()
        check(tmp.renameTo(mpvDllFile)) { "Failed to move $tmp to $mpvDllFile" }
        println("Downloaded and verified runtime/libmpv-2.dll")
    }
}

subprojects {
    configurations.all {
        resolutionStrategy.force(
            "com.fasterxml.jackson.module:jackson-module-kotlin:2.18.3",
            "com.fasterxml.jackson.databind:jackson-databind:2.18.3",
            "com.fasterxml.jackson.core:jackson-databind:2.18.3",
            "com.fasterxml.jackson.core:jackson-core:2.18.3",
            "com.fasterxml.jackson.core:jackson-annotations:2.18.3",
            "com.fasterxml.jackson.dataformat:jackson-dataformat-cbor:2.18.3"
        )
    }

    plugins.withType<JavaPlugin> {
        configure<JavaPluginExtension> {
            sourceCompatibility = JavaVersion.VERSION_21
            targetCompatibility = JavaVersion.VERSION_21
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.release.set(21)
    }

    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        jvmArgs("--enable-native-access=ALL-UNNAMED")
    }
}
