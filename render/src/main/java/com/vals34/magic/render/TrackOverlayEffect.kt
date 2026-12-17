package com.vals34.magic.render

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.vals34.magic.vision.TrackData

/**
 * Effet GL Media3 qui incruste jusqu'à 4 overlays d'après [TrackData], sans aucune détection.
 * Structure reprise de l'exemple officiel Media3 « PeriodicVignetteShaderProgram »
 * (androidx/media, demos/transformer, Apache-2.0) : BaseGlShaderProgram + GlProgram, un seul
 * passage plein écran ; le fragment shader applique l'homographie de chaque slot.
 */
@OptIn(UnstableApi::class)
class TrackOverlayEffect(
    private val track: TrackData,
    private val overlays: List<SlotOverlaySpec>,
) : GlEffect {
    init {
        require(overlays.size <= SlotUniforms.MAX_SLOTS) { "au plus ${SlotUniforms.MAX_SLOTS} overlays" }
    }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        TrackOverlayShaderProgram(track, overlays, useHdr)
}

@OptIn(UnstableApi::class)
internal class TrackOverlayShaderProgram(
    private val track: TrackData,
    private val overlays: List<SlotOverlaySpec>,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {
    private val glProgram: GlProgram
    private val overlayTex = IntArray(SlotUniforms.MAX_SLOTS)
    private var texWidth = 0
    private var texHeight = 0

    init {
        try {
            glProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            glProgram.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            // Texture vide (1x1 transparente) pour les slots inutilisés : le sampler reste valide.
            val empty = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            for (i in 0 until SlotUniforms.MAX_SLOTS) {
                overlayTex[i] = GlUtil.createTexture(overlays.getOrNull(i)?.bitmap ?: empty)
            }
            empty.recycle()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        texWidth = inputWidth
        texHeight = inputHeight
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val idx = SlotUniforms.indexAt(track, presentationTimeUs)
            val frame = if (idx >= 0) track.frames[idx] else null
            val next = if (idx >= 0 && idx + 1 < track.frames.size) track.frames[idx + 1] else null
            val slots = SlotUniforms.compute(track, frame, next, overlays.map { it.placement }, texWidth, texHeight)
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            for (i in 0 until SlotUniforms.MAX_SLOTS) {
                val s = slots.getOrNull(i)
                glProgram.setSamplerTexIdUniform("uOverlay$i", overlayTex[i], i + 1)
                glProgram.setFloatsUniform("uM$i", s?.matrix ?: IDENTITY)
                glProgram.setFloatsUniform("uP$i", if (s == null) ZERO4 else floatArrayOf(s.opacity, s.gain, s.blurU, s.blurV))
            }
            glProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            glProgram.delete()
            for (t in overlayTex) if (t != 0) GlUtil.deleteTexture(t)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    private companion object {
        val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        val ZERO4 = floatArrayOf(0f, 0f, 0f, 0f)

        // Même vertex shader que vertex_shader_copy_es2.glsl de Media3 (Apache-2.0).
        const val VERTEX_SHADER = """
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = aFramePosition;
  vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
}
"""

        const val FRAGMENT_SHADER = """
precision highp float;
uniform sampler2D uTexSampler;
uniform sampler2D uOverlay0;
uniform sampler2D uOverlay1;
uniform sampler2D uOverlay2;
uniform sampler2D uOverlay3;
uniform mat3 uM0;
uniform mat3 uM1;
uniform mat3 uM2;
uniform mat3 uM3;
// x = opacité, y = gain de luminosité, zw = flou de bougé (en u,v de l'overlay)
uniform vec4 uP0;
uniform vec4 uP1;
uniform vec4 uP2;
uniform vec4 uP3;
varying vec2 vTexSamplingCoord;

vec3 applySlot(vec3 color, sampler2D ov, mat3 m, vec4 p) {
  if (p.x <= 0.0) return color;
  vec3 q = m * vec3(vTexSamplingCoord, 1.0);
  if (q.z <= 0.0) return color;
  vec2 uv = q.xy / q.z;
  vec2 blur = p.zw;
  if (uv.x < -0.2 || uv.x > 1.2 || uv.y < -0.2 || uv.y > 1.2) return color;
  vec4 acc = vec4(0.0);
  for (int k = 0; k < 5; k++) {
    vec2 u = uv + blur * (float(k) * 0.25 - 0.5);
    float inside = step(0.0, u.x) * step(u.x, 1.0) * step(0.0, u.y) * step(u.y, 1.0);
    vec4 s = texture2D(ov, clamp(u, 0.0, 1.0));
    acc += vec4(s.rgb * s.a, s.a) * inside;
  }
  acc *= 0.2;
  if (acc.a <= 0.0) return color;
  vec3 rgb = min(acc.rgb / acc.a * p.y, vec3(1.0));
  return mix(color, rgb, acc.a * p.x);
}

void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  vec3 rgb = c.rgb;
  rgb = applySlot(rgb, uOverlay0, uM0, uP0);
  rgb = applySlot(rgb, uOverlay1, uM1, uP1);
  rgb = applySlot(rgb, uOverlay2, uM2, uP2);
  rgb = applySlot(rgb, uOverlay3, uM3, uP3);
  gl_FragColor = vec4(rgb, c.a);
}
"""
    }
}
