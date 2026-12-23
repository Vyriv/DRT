import java.security.KeyFactory
import java.security.MessageDigest
import java.security.GeneralSecurityException
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.HexFormat

plugins { `java-library` }
group = "dev.vy.updater"
version = "1.1.1"
repositories { mavenCentral() }
dependencies {
    implementation("com.google.code.gson:gson:2.11.0")
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
java { toolchain { languageVersion.set(JavaLanguageVersion.of(25)) } }
tasks.withType<JavaCompile>().configureEach { options.release.set(25) }
tasks.withType<Test>().configureEach { useJUnitPlatform() }
val trustKeyFile = layout.projectDirectory.file("src/main/resources/dev/vy/updater/update-public-key.txt")
val productionKeyFingerprint = "afc5da775577b1258772a0d7e4005a459c385e987737f7a81f89326db856d977"
val validateUpdateTrustKey by tasks.registering {
    group = "verification"
    description = "Validates the embedded production Ed25519 update public key."
    inputs.file(trustKeyFile)
    inputs.property("productionKeyFingerprint", productionKeyFingerprint)
    doLast {
        val value = trustKeyFile.asFile.readText().trim()
        require(value.isNotEmpty()) { "The production updater public key is empty." }
        val decoded = try {
            Base64.getDecoder().decode(value)
        } catch (exception: IllegalArgumentException) {
            throw GradleException("The production updater public key is invalid Base64.", exception)
        }
        try {
            KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(decoded))
        } catch (exception: GeneralSecurityException) {
            throw GradleException("The production updater public key is not a valid Ed25519 public key.", exception)
        }
        val fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(decoded))
        require(fingerprint == productionKeyFingerprint) { "The updater public key does not match the production signing key." }
    }
}
tasks.processResources { dependsOn(validateUpdateTrustKey) }
val workerJar by tasks.registering(Jar::class) {
    dependsOn(tasks.classes)
    archiveFileName.set("worker.jar")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    destinationDirectory.set(layout.buildDirectory.dir("worker"))
    manifest.attributes["Main-Class"] = "dev.vy.updater.InstallWorker"
    from(sourceSets.main.get().output)
    from({ configurations.runtimeClasspath.get().map { zipTree(it) } })
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    exclude("META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA", "module-info.class")
}
tasks.jar {
    dependsOn(workerJar)
    from(workerJar.flatMap { it.archiveFile }) { into("dev/vy/updater") }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
val updaterLibraryJar = tasks.jar.flatMap { it.archiveFile }
tasks.test {
    dependsOn(tasks.jar)
    inputs.file(updaterLibraryJar)
    systemProperty("updaterLibraryJar", updaterLibraryJar.get().asFile.absolutePath)
}
