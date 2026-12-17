plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // API OpenCV Java : fournie à l'exécution par l'AAR org.opencv:opencv dans l'app,
    // et par openpnp (natifs desktop inclus) pour les tests JVM.
    compileOnly(libs.opencv.jvm)
    testImplementation(libs.opencv.jvm)
    testImplementation(libs.junit)
}

tasks.test {
    maxHeapSize = "2g"
    // Vraies vidéos de test (jamais générées) : testdata/footage, ou le kit de test de la box.
    // Absentes (CI) → les tests sur vidéo sont ignorés (Assume), les autres tournent.
    systemProperty("magic.footage.dir", rootProject.file("testdata/footage").absolutePath)
    systemProperty("magic.results.dir", System.getenv("MAGIC_RESULTS_DIR") ?: rootProject.file("build/test-results-media").absolutePath)
    systemProperty("magic.repo.dir", rootProject.projectDir.absolutePath)
    inputs.dir(rootProject.file("render/src/main/assets"))
    testLogging {
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
