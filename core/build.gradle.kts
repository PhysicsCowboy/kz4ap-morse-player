import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(libs.jsoup)
    implementation(libs.serialization.json)
    testImplementation(libs.junit)
}

tasks.test {
    // Optional: a folder of real EPUB files to run the importer against (never committed).
    systemProperty("epubDir", providers.gradleProperty("epubDir").getOrElse(""))
    testLogging { showStandardStreams = true }
}
