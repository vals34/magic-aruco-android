package com.vals34.magic

import android.app.Application
import android.os.StrictMode
import org.opencv.android.OpenCVLoader

class MagicApplication : Application() {
    /** Remplaçable par les tests (faux vision/render/link). */
    lateinit var deps: MagicDeps

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().detectLeakedClosableObjects().penaltyLog().build())
        }
        runCatching { OpenCVLoader.initLocal() }
        if (!::deps.isInitialized) deps = AndroidDeps(this)
        // Reprise après un kill : une prédiction en attente relance le rendu.
        runCatching { deps.engine.restore() }
    }
}
