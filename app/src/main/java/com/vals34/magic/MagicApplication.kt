package com.vals34.magic

import android.app.Application
import android.os.StrictMode
import com.vals34.magic.communication.LocalNetworkServer
import com.vals34.magic.communication.PredictionReceiver
import org.opencv.android.OpenCVLoader

class MagicApplication : Application() {
    lateinit var predictionReceiver: PredictionReceiver
        private set
    lateinit var localNetworkServer: LocalNetworkServer
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        if (BuildConfig.DEBUG) {
            enableStrictMode()
        }
        OpenCVLoader.initLocal()
        predictionReceiver = PredictionReceiver()
        localNetworkServer = LocalNetworkServer(predictionReceiver)
    }

    private fun enableStrictMode() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectAll()
                .penaltyLog()
                .build(),
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectAll()
                .penaltyLog()
                .build(),
        )
    }

    companion object {
        lateinit var instance: MagicApplication
            private set
    }
}
