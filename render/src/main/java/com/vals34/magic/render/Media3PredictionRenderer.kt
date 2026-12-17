package com.vals34.magic.render

import android.content.Context
import kotlinx.coroutines.flow.Flow

/**
 * Media3 Transformer (Apache-2.0) + effet GL maison (BaseGlShaderProgram) qui projette
 * jusqu'à 4 overlays par homographie, frame par frame, d'après TrackData.
 */
class Media3PredictionRenderer(private val context: Context) : PredictionRenderer {
    override fun render(request: RenderRequest): Flow<RenderProgress> = TODO("W1 render")
}
