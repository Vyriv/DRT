plugins { `java-library` }

group = "dev.vy.pricing"
version = "2.0.4"

repositories { mavenCentral() }

dependencies {
    compileOnly("com.google.code.gson:gson:2.11.0")
    testImplementation("com.google.code.gson:gson:2.11.0")
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(21)) }
}

tasks.withType<JavaCompile>().configureEach { options.release.set(21) }
tasks.withType<Test>().configureEach { useJUnitPlatform() }
tasks.withType<Jar>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    archiveBaseName.set("vyriv-pricing-client")
}
