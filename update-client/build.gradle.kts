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
val trustKey = providers.environmentVariable("VYRIV_UPDATE_PUBLIC_KEY").orElse("")
tasks.processResources {
    inputs.property("trustKey", trustKey)
    filesMatching("dev/vy/updater/update-public-key.txt") { expand("trustKey" to trustKey.get()) }
}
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
