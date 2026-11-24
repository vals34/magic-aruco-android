package com.vals34.magic.video

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Filet WorkManager : relance le [RenderForegroundService] si le processus
 * est tué pendant un pré-rendu (écran éteint, éviction mémoire), et attend
 * un état terminal. Travail unique : pas de rendus concurrents.
 */
class RenderWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val sourcePath = inputData.getString(KEY_SOURCE) ?: return Result.failure()
        val outputPath = inputData.getString(KEY_OUTPUT) ?: return Result.failure()
        val source = File(sourcePath)
        val output = File(outputPath)
        if (!source.isFile) return Result.failure()

        if (RenderSession.state.value !is RenderSession.State.Running) {
            RenderForegroundService.start(applicationContext, source, output)
        }

        val terminal = withTimeoutOrNull(TIMEOUT_MS) {
            RenderSession.state.first { it is RenderSession.State.Success || it is RenderSession.State.Failed }
        } ?: return Result.retry()

        return if (terminal is RenderSession.State.Success) Result.success() else Result.failure()
    }

    companion object {
        const val UNIQUE_NAME = "magic-aruco-render"
        const val KEY_SOURCE = "source"
        const val KEY_OUTPUT = "output"
        private const val TIMEOUT_MS = 30 * 60 * 1000L

        fun enqueue(context: Context, source: File, output: File) {
            val request = OneTimeWorkRequestBuilder<RenderWorker>()
                .setInputData(
                    workDataOf(
                        KEY_SOURCE to source.absolutePath,
                        KEY_OUTPUT to output.absolutePath,
                    ),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_NAME,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }
    }
}
