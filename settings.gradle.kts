pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "magic-aruco-android"
include(":app")
// v0.6 : modules indépendants (voir PLAN-v0.6.md)
include(":vision") // W1 : JVM pur, détection ArUco + suivi + géométrie (tests sur vraies vidéos)
include(":render") // W1 : Android, rendu offline Media3 Transformer + effet GL
include(":link")   // W2 : Android, appairage émetteur/récepteur + messages + SMS
