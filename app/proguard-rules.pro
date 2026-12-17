# OpenCV : JNI + réflexion sur les classes Java du SDK officiel.
-keep class org.opencv.** { *; }
-keepclassmembers class org.opencv.** { *; }
-dontwarn org.opencv.**

# Media3 / ExoPlayer / Transformer
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# WorkManager et coroutines : les règles par défaut d'AndroidX suffisent en général.



# Protocole :link et projet (kotlinx.serialization) : les règles livrées avec la bibliothèque
# gardent les sérialiseurs générés ; on garde aussi les modèles par prudence (préversion).
-keep class com.vals34.magic.link.** { *; }
-keep class com.vals34.magic.data.** { *; }

# CameraX
-keep class androidx.camera.** { *; }
-dontwarn androidx.camera.**
