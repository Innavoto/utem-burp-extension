// UTEM Burp Suite extension — Gradle build.
//
// Produces a single fat jar via the Shadow plugin. Burp loads the
// jar via Extensions → Add → Java → Select File. Montoya is the
// PortSwigger-supported successor to the legacy Burp Extender API
// (the legacy IBurpExtender interface is deprecated as of Burp 2023+).
//
// Why compileOnly for Montoya: Burp itself provides the Montoya API
// classes at runtime. Bundling them produces a `LinkageError` when
// loaded into Burp.

import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    kotlin("jvm") version "1.9.23"
    kotlin("plugin.serialization") version "1.9.23"
    id("com.github.johnrengelman.shadow") version "8.1.1"
}

group = "com.innavoto.utem"
version = "0.1.0"

repositories {
    mavenCentral()
}

dependencies {
    // Burp Montoya API — provided by Burp Suite at runtime.
    compileOnly("net.portswigger.burp.extensions:montoya-api:2026.4")

    // Kotlin stdlib + coroutines for off-EDT HTTP calls.
    implementation(kotlin("stdlib"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.0")

    // HTTP client + JSON.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")

    // Tests.
    testImplementation("net.portswigger.burp.extensions:montoya-api:2026.4")
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// Compile against JDK 17 bytecode so the produced jar loads in any Burp
// install on JDK 17+ (Burp's minimum). We don't pin the build-time JDK
// via toolchain — that forces an exact-version download. Instead we set
// release=17 on the compiler tasks so any local JDK >= 17 builds an
// identical artifact.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "failed", "skipped")
    }
}

tasks.named<ShadowJar>("shadowJar") {
    archiveBaseName.set("utem-burp-extension")
    archiveClassifier.set("")
    archiveVersion.set(project.version.toString())
    // Reproducible builds — keeps the jar SHA stable across rebuilds
    // when sources are unchanged.
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    // Burp doesn't tolerate signed-jar metadata in fat jars.
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    manifest {
        attributes(
            "Implementation-Title" to "UTEM Burp Suite Extension",
            "Implementation-Version" to project.version,
            "Implementation-Vendor" to "Innavoto India Pvt Ltd",
        )
    }
}

tasks.named("build") {
    dependsOn("shadowJar")
}
