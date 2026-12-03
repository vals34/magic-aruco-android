package com.vals34.magic.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.vals34.magic.MagicApplication
import com.vals34.magic.R
import com.vals34.magic.device.DeviceCapabilities
import com.vals34.magic.device.OemBackgroundHelper
import com.vals34.magic.video.PlayerController
import com.vals34.magic.video.RenderForegroundService
import com.vals34.magic.video.RenderSession
import com.vals34.magic.video.RenderWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Écran unique, adaptatif (téléphone / tablette, portrait / paysage, encoches).
 * ExoPlayer est attaché dans `onStart` et relâché dans `onStop`.
 */
class MainActivity : AppCompatActivity() {
    private val player = PlayerController()
    private val app: MagicApplication get() = application as MagicApplication
    private lateinit var capabilities: DeviceCapabilities

    private val pickVideo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val status = findViewById<TextView>(R.id.status)
        status.setText(R.string.status_importing)
        lifecycleScope.launch {
            val copied = withContext(Dispatchers.IO) {
                runCatching { copySource(uri) }
            }
            val bytes = copied.getOrNull() ?: 0L
            if (copied.isSuccess && bytes > 0L) {
                status.text = getString(R.string.status_source_imported_size, formatSize(bytes))
                showFile(File(filesDir, SOURCE_NAME))
            } else {
                status.setText(R.string.status_import_failed)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applyWindowInsets()

        capabilities = DeviceCapabilities(this)
        renderCapabilitiesLabel()

        val status = findViewById<TextView>(R.id.status)
        findViewById<Button>(R.id.btn_import).setOnClickListener {
            pickVideo.launch(arrayOf("video/*"))
        }
        findViewById<Button>(R.id.btn_listen).setOnClickListener {
            startListening(status)
        }
        findViewById<Button>(R.id.btn_render).setOnClickListener {
            maybeRequestNotificationPermission()
            startRender(status)
        }
        findViewById<Button>(R.id.btn_play).setOnClickListener {
            val preview = previewFile()
            if (preview == null) {
                status.setText(R.string.status_no_output)
            } else {
                player.play(preview)
            }
        }
        findViewById<Button>(R.id.btn_battery).setOnClickListener {
            Toast.makeText(this, R.string.battery_guidance, Toast.LENGTH_LONG).show()
            OemBackgroundHelper.openBatterySettings(this)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                RenderSession.state.collect { state ->
                    status.text = when (state) {
                        is RenderSession.State.Idle -> idleStatus()
                        is RenderSession.State.Running -> getString(
                            R.string.status_rendering,
                            (state.progress * 100).toInt(),
                        )
                        is RenderSession.State.Success -> getString(R.string.status_render_done)
                        is RenderSession.State.Failed -> getString(R.string.status_render_failed, state.message)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        player.attach(this, findViewById(R.id.player_view))
        restorePreview()
    }

    override fun onStop() {
        player.release()
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) {
            app.localNetworkServer.stop()
        }
        super.onDestroy()
    }


    private fun copySource(uri: Uri): Long {
        val dest = File(filesDir, SOURCE_NAME)
        val tmp = File(filesDir, "$SOURCE_NAME.part")
        contentResolver.openInputStream(uri)?.use { input ->
            tmp.outputStream().use { output -> input.copyTo(output) }
        } ?: error("stream")
        if (tmp.length() <= 0L) {
            tmp.delete()
            error("empty")
        }
        if (dest.exists() && !dest.delete()) {
            error("replace")
        }
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
        }
        return dest.length()
    }

    private fun idleStatus(): String {
        val source = File(filesDir, SOURCE_NAME)
        return if (source.isFile && source.length() > 0L) {
            getString(R.string.status_source_imported_size, formatSize(source.length()))
        } else {
            getString(R.string.status_idle)
        }
    }

    private fun previewFile(): File? {
        val source = File(filesDir, SOURCE_NAME).takeIf { it.isFile && it.length() > 0L }
        val output = RenderSession.lastOutput?.takeIf { it.isFile && it.length() > 0L }
        return listOfNotNull(source, output).maxByOrNull { it.lastModified() }
    }

    private fun restorePreview() {
        previewFile()?.let { showFile(it) }
    }

    private fun showFile(file: File) {
        if (file.isFile && file.length() > 0L) {
            player.play(file)
        }
    }

    private fun formatSize(bytes: Long): String {
        val mo = bytes / (1024.0 * 1024.0)
        return if (mo >= 1.0) {
            String.format(java.util.Locale.FRANCE, "%.1f Mo", mo)
        } else {
            val ko = bytes / 1024.0
            String.format(java.util.Locale.FRANCE, "%.0f Ko", ko)
        }
    }

    private fun applyWindowInsets() {
        val root = findViewById<android.view.View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun renderCapabilitiesLabel() {
        val label = findViewById<TextView>(R.id.capabilities)
        val plan = capabilities.planFor(1920, 1080, 30)
        val kind = getString(
            if (plan.useSoftwareEncoder) R.string.status_encoder_sw else R.string.status_encoder_hw,
        )
        label.text = getString(
            R.string.status_capabilities,
            plan.outputWidth,
            plan.outputHeight,
            plan.frameRate,
            kind,
            plan.detectMaxWidth,
        )
    }

    private fun startListening(status: TextView) {
        app.localNetworkServer.start(lifecycleScope)
        if (capabilities.hasTelephony) {
            maybeRequestSmsPermission()
            status.setText(R.string.status_listening_sms)
        } else {
            status.setText(R.string.status_no_sms)
        }
    }

    private fun startRender(status: TextView) {
        if (app.predictionReceiver.filledSlots().isEmpty()) {
            status.setText(R.string.status_no_prediction)
            return
        }
        val source = File(filesDir, SOURCE_NAME)
        if (!source.isFile) {
            status.setText(R.string.status_no_source)
            return
        }
        val output = File(filesDir, OUTPUT_NAME)
        RenderForegroundService.start(this, source, output)
        RenderWorker.enqueue(this, source, output)
    }

    private fun maybeRequestSmsPermission() {
        if (!capabilities.hasTelephony) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.RECEIVE_SMS), REQ_SMS)
        }
    }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
    }

    companion object {
        const val SOURCE_NAME = "base.mp4"
        const val OUTPUT_NAME = "prediction.mp4"
        private const val REQ_SMS = 100
        private const val REQ_NOTIF = 101
    }
}
