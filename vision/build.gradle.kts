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
    // Vidéos réelles de test : téléchargées par tools/fetch_test_footage.sh dans testdata/footage
    systemProperty("magic.footage.dir", rootProject.file("testdata/footage").absolutePath)
    systemProperty("magic.results.dir", rootProject.file("build/test-results-media").absolutePath)
}
