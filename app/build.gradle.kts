import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    // Compilateur Compose officiel de Kotlin 2.x (même version que le plugin Kotlin du catalogue).
    id("org.jetbrains.kotlin.plugin.compose") version libs.versions.kotlin.get()
}

// Versions propres à l'UI (W3). Déclarées ici pour ne pas toucher le catalogue partagé
// pendant le travail en parallèle ; l'intégrateur peut les y déplacer.
val composeBom = "2025.01.01" // Compose 1.7.x, compatible compileSdk 35
val navigationCompose = "2.8.5"
val robolectric = "4.14.1"
val roborazzi = "1.40.1"
val androidxTestCore = "1.6.1"

// Point 8 (branche perf/v08-opencv uniquement) : permet de remplacer l'AAR OpenCV officiel par
// l'AAR réduit construit par le workflow opencv-minimal.yml (-PmagicOpencvAar=/chemin.aar).
val magicOpencvAar: String? = providers.gradleProperty("magicOpencvAar").orNull

// Robolectric télécharge ses jars android-all au moment du test via son propre fetcher HTTP,
// hors du cache Gradle, et reçoit parfois des HTTP 429 de Maven Central en CI. On résout ces
// artefacts avec Gradle, on les copie dans build/ et on force Robolectric en mode hors-ligne :
// les tests unitaires ne dépendent plus d'un accès réseau au runtime.
val robolectricAndroidAllSdk34 = configurations.create("robolectricAndroidAllSdk34") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}
val robolectricAndroidAllSdk35 = configurations.create("robolectricAndroidAllSdk35") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}
val robolectricDepsDir = layout.buildDirectory.dir("robolectric-deps")
val syncRobolectricDeps = tasks.register<Sync>("syncRobolectricDeps") {
    from(robolectricAndroidAllSdk34)
    from(robolectricAndroidAllSdk35)
    into(robolectricDepsDir)
}

android {
    namespace = "com.vals34.magic"
    compileSdk = 35
    val ndkDir = System.getenv("ANDROID_HOME")?.let { "$it/ndk/27.2.12479018" }
    if (ndkDir != null && file(ndkDir).isDirectory) {
        ndkVersion = "27.2.12479018"
    }

    defaultConfig {
        applicationId = "com.vals34.magic"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "0.7.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Clé release HORS du dépôt : fichier keystore.properties désigné par MAGIC_KEYSTORE_PROPERTIES
    // (storeFile, storePassword, keyAlias, keyPassword). Sans lui, la release est signée en debug.
    val releaseProps = System.getenv("MAGIC_KEYSTORE_PROPERTIES")?.let(::File)?.takeIf { it.isFile }
        ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
    signingConfigs {
        getByName("debug")
        if (releaseProps != null) {
            create("release") {
                storeFile = File(releaseProps.getProperty("storeFile"))
                storePassword = releaseProps.getProperty("storePassword")
                keyAlias = releaseProps.getProperty("keyAlias")
                keyPassword = releaseProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName(if (releaseProps != null) "release" else "debug")
        }
        debug {
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            isUniversalApk = false // 0.7 : seuls arm64-v8a et armeabi-v7a sont livrés (l APK universel de 160 Mo faisait manquer de mémoire la CI)
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        resources {
            excludes += setOf(
                "META-INF/LICENSE", "META-INF/LICENSE.txt", "META-INF/NOTICE", "META-INF/NOTICE.txt",
                "META-INF/LICENSE.md", "META-INF/LICENSE-notice.md", "META-INF/AL2.0", "META-INF/LGPL2.1",
            )
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable")
    }

    sourceSets {
        // Faux vision/render/link partagés entre tests JVM (Robolectric) et tests sur émulateur.
        getByName("test").java.srcDir("src/sharedTest/java")
        getByName("androidTest").java.srcDir("src/sharedTest/java")
        // Vraies vidéos ArUco déjà versionnées par :render (nishant-1-5/aruco_detection, BSD-2) : pas de copie.
        getByName("androidTest").assets.srcDir("../render/src/androidTest/assets")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.dependsOn(syncRobolectricDeps)
            it.systemProperty("robolectric.offline", "true")
            it.systemProperty("robolectric.dependency.dir", robolectricDepsDir.get().asFile.absolutePath)
            it.systemProperty("robolectric.graphicsMode", "NATIVE")
            // Captures d'écran Roborazzi (Robolectric) de chaque écran.
            it.systemProperty("roborazzi.test.record", "true")
            it.systemProperty("magic.screens.dir", rootProject.file("build/screens").absolutePath)
            it.maxHeapSize = "2g"
        }
    }
}

// Tests JVM (Robolectric + captures Compose) sur la variante debug seulement : l'activité hôte
// des tests Compose vient de ui-test-manifest, déclaré en debugImplementation.
androidComponents {
    beforeVariants(selector().withBuildType("release")) { v ->
        (v as? com.android.build.api.variant.HasUnitTestBuilder)?.enableUnitTest = false
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.google.material)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.service)

    // Jetpack Compose + Material 3 (androidx, Apache-2.0)
    implementation(platform("androidx.compose:compose-bom:$composeBom"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    // Icônes du lecteur façon VLC (Material Icons, Apache-2.0) ; R8 ne garde que celles utilisées.
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:$navigationCompose")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.transformer)

    if (magicOpencvAar != null) implementation(files(magicOpencvAar)) else implementation(libs.opencv)
    implementation(project(":vision"))
    implementation(project(":render"))
    implementation(project(":link"))

    // CameraX (d'après android/camera-samples CameraXVideo, Apache-2.0)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation("androidx.camera:camera-video:1.5.3")

    // QR : journeyapps/zxing-android-embedded (Apache-2.0), sans Google Play
    implementation(libs.zxing.android.embedded)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation("org.robolectric:robolectric:$robolectric")
    // Jars android-all préchargés pour Robolectric hors-ligne (SDK 34 et 35). Configurations
    // séparées : dans une même configuration, Gradle ne garderait que la version la plus haute.
    robolectricAndroidAllSdk34("org.robolectric:android-all-instrumented:14-robolectric-10818077-i7")
    robolectricAndroidAllSdk35("org.robolectric:android-all-instrumented:15-robolectric-12650502-i7")
    testImplementation("androidx.test:core:$androidxTestCore")
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(platform("androidx.compose:compose-bom:$composeBom"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:$roborazzi")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:$roborazzi")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:$roborazzi")

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform("androidx.compose:compose-bom:$composeBom"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}

// CI : après les tests sur émulateur (réussis ou non), affiche les mesures des tests de bout en bout
// (logcat, tags MagicE2E / RenderInstrumentedTest) dans le journal GitHub Actions.
val e2eLogcat = tasks.register("printE2eLogcat") {
    val adb = android.adbExecutable
    doLast {
        runCatching {
            val p = ProcessBuilder(adb.absolutePath, "logcat", "-d", "-s", "MagicE2E:I", "RenderInstrumentedTest:I")
                .redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            println("=== Mesures e2e (logcat) ===")
            println(out)
        }.onFailure { e -> println("logcat indisponible : " + e.message) }
    }
}
tasks.matching { it.name == "connectedDebugAndroidTest" }.configureEach { finalizedBy(e2eLogcat) }
