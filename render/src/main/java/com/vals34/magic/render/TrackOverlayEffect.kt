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
import com.vals34.magic.vision.PaperFill
import com.vals34.magic.vision.TrackData

/**
 * Effet GL Media3 qui, d'après [TrackData] (aucune détection) :
 * 1. efface chaque marqueur en le remplaçant par le papier filmé autour de lui (interpolation
 *    de bord « Coons patch », recalculée à chaque image : lumière, ombre, flou suivent la vidéo) ;
 * 2. « imprime » la prédiction de son emplacement en mode produit (encre × papier réel) ;
 * 3. efface aussi les marqueurs présents sans prédiction ([eraseUnassigned]).
 * Homographie inverse évaluée par fragment (perspective exacte, pas de maillage affine).
 * [debug] : contour vert du marqueur suivi et rouge de la zone remplacée (diagnostic d'alignement).
 * Structure reprise de l'exemple officiel Media3 « PeriodicVignetteShaderProgram »
 * (androidx/media, demos/transformer, Apache-2.0).
 */
@OptIn(UnstableApi::class)
class TrackOverlayEffect(
    private val track: TrackData,
    private val overlays: List<SlotOverlaySpec>,
    private val eraseUnassigned: Boolean = true,
    private val debug: Boolean = false,
) : GlEffect {
    init {
        require(overlays.size <= SlotUniforms.MAX_SLOTS) { "au plus " + SlotUniforms.MAX_SLOTS + " overlays" }
    }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        TrackOverlayShaderProgram(track, overlays, eraseUnassigned, debug, useHdr)
}

@OptIn(UnstableApi::class)
internal class TrackOverlayShaderProgram(
    private val track: TrackData,
    overlays: List<SlotOverlaySpec>,
    eraseUnassigned: Boolean,
    private val debug: Boolean,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {
    private val glProgram: GlProgram
    private val layers = SlotUniforms.plan(track, overlays.map { it.placement }, eraseUnassigned)
    private val inkTex = IntArray(SlotUniforms.MAX_SLOTS)
    private var texWidth = 0
    private var texHeight = 0
    private var frameCount = 0
    private val edgeProgram: GlProgram
    private val edgeTex: Int
    private val edgeFbo: Int

    init {
        try {
            glProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            glProgram.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            edgeProgram = GlProgram(VERTEX_SHADER, EDGE_SHADER)
            edgeProgram.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            edgeTex = GlUtil.createTexture(EDGE_W, EDGE_H, false)
            edgeFbo = GlUtil.createFboForTexture(edgeTex)
            // Texture vide (1x1 transparente) pour les couches sans encre : le sampler reste valide.
            val empty = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            for (i in 0 until SlotUniforms.MAX_SLOTS) {
                val bmp = layers.getOrNull(i)?.inkIndex?.takeIf { it >= 0 }?.let { overlays[it].bitmap }
                inkTex[i] = GlUtil.createTexture(bmp ?: empty)
                if (bmp != null) mipmap(inkTex[i], bmp)
            }
            empty.recycle()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    /** Mipmaps (texture carrée puissance de 2) : l'encre réduite reste douce, comme filmée. */
    private fun mipmap(tex: Int, bmp: Bitmap) {
        val pot = bmp.width == bmp.height && bmp.width > 0 && (bmp.width and (bmp.width - 1)) == 0
        if (!pot) return
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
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
            val slots = SlotUniforms.compute(track, frame, next, layers, texWidth, texHeight)
            val g = floatArrayOf(PaperFill.FILL_MARGIN, PaperFill.FEATHER, PaperFill.RING_START, PaperFill.RING_STEP)
            // Passe 1 : bords papier (anneau autour de chaque marqueur) dans une petite texture 64x20,
            // une seule fois par image, au lieu de 24 lectures par pixel remplacé.
            val prevFbo = IntArray(1)
            val prevViewport = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, prevFbo, 0)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, prevViewport, 0)
            GlUtil.focusFramebufferUsingCurrentContext(edgeFbo, EDGE_W, EDGE_H)
            edgeProgram.use()
            edgeProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            for (i in 0 until SlotUniforms.MAX_SLOTS) edgeProgram.setFloatsUniform("uB" + i, slots.getOrNull(i)?.toTex ?: IDENTITY)
            edgeProgram.setFloatsUniform("uG", g)
            edgeProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prevFbo[0])
            GLES20.glViewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3])
            // Passe 2 : image complète.
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            glProgram.setSamplerTexIdUniform("uEdge", edgeTex, SlotUniforms.MAX_SLOTS + 1)
            for (i in 0 until SlotUniforms.MAX_SLOTS) {
                val s = slots.getOrNull(i)
                glProgram.setSamplerTexIdUniform("uInk" + i, inkTex[i], i + 1)
                glProgram.setFloatsUniform("uF" + i, s?.toPlane ?: IDENTITY)
                glProgram.setFloatsUniform("uB" + i, s?.toTex ?: IDENTITY)
                glProgram.setFloatsUniform("uR" + i, s?.rect ?: UNIT_RECT)
                glProgram.setFloatsUniform("uP" + i, s?.params ?: ZERO4)
            }
            glProgram.setFloatsUniform("uG", g)
            glProgram.setFloatsUniform("uH", floatArrayOf(PaperFill.INK_STRENGTH, PaperFill.GRAIN / 255f, (frameCount++ % 64).toFloat(), if (debug) 1f else 0f))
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
            edgeProgram.delete()
            GlUtil.deleteFbo(edgeFbo)
            GlUtil.deleteTexture(edgeTex)
            for (t in inkTex) if (t != 0) GlUtil.deleteTexture(t)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    private companion object {
        val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        val ZERO4 = floatArrayOf(0f, 0f, 0f, 0f)
        val UNIT_RECT = floatArrayOf(0f, 0f, 1f, 1f)

        // Même vertex shader que vertex_shader_copy_es2.glsl de Media3 (Apache-2.0).
        const val VERTEX_SHADER = """
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = aFramePosition;
  vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
}
"""

        const val EDGE_W = 64
        const val EDGE_H = 20

        // Passe 1 : anneau de papier (plus clair de 3 échantillons vers l'extérieur) le long des 4 côtés
        // et aux 4 coins de chaque couche ; même calcul que PaperFill / CpuCompositor côté JVM.
        const val EDGE_SHADER = """
precision highp float;
uniform sampler2D uTexSampler;
uniform mat3 uB0;
uniform mat3 uB1;
uniform mat3 uB2;
uniform mat3 uB3;
uniform vec4 uG;

// w = 1 si le point est dans l'image, sinon luma = -1 pour ne jamais être choisi.
vec4 src(mat3 B, vec2 p) {
  vec3 q = B * vec3(p, 1.0);
  vec2 st = q.xy / q.z;
  float ok = step(0.0, st.x) * step(st.x, 1.0) * step(0.0, st.y) * step(st.y, 1.0);
  return vec4(texture2D(uTexSampler, clamp(st, 0.0, 1.0)).rgb, ok);
}

const vec3 LUMA = vec3(0.299, 0.587, 0.114);
vec4 brighter(vec4 a, vec4 b) {
  float la = a.w > 0.5 ? dot(a.rgb, LUMA) : -1.0;
  float lb = b.w > 0.5 ? dot(b.rgb, LUMA) : -1.0;
  return la >= lb ? a : b;
}

vec4 ring(mat3 B, vec2 p, vec2 d) {
  return brighter(brighter(src(B, p), src(B, p + d * uG.w)), src(B, p + d * (2.0 * uG.w)));
}
void main() {
  float col = floor(gl_FragCoord.x);
  float row = floor(gl_FragCoord.y);
  float layer = floor(row / 5.0);
  float side = row - layer * 5.0;
  mat3 B = layer < 0.5 ? uB0 : (layer < 1.5 ? uB1 : (layer < 2.5 ? uB2 : uB3));
  float f = uG.x;
  float r = uG.z;
  float d = 0.7071;
  float pv = col / 63.0 * (1.0 + 2.0 * f) - f;
  vec4 v = vec4(0.0);
  if (side < 0.5) v = ring(B, vec2(pv, -r), vec2(0.0, -1.0));
  else if (side < 1.5) v = ring(B, vec2(pv, 1.0 + r), vec2(0.0, 1.0));
  else if (side < 2.5) v = ring(B, vec2(-r, pv), vec2(-1.0, 0.0));
  else if (side < 3.5) v = ring(B, vec2(1.0 + r, pv), vec2(1.0, 0.0));
  else if (col < 0.5) v = ring(B, vec2(-r, -r), vec2(-d, -d));
  else if (col < 1.5) v = ring(B, vec2(1.0 + r, -r), vec2(d, -d));
  else if (col < 2.5) v = ring(B, vec2(1.0 + r, 1.0 + r), vec2(d, d));
  else if (col < 3.5) v = ring(B, vec2(-r, 1.0 + r), vec2(-d, d));
  gl_FragColor = v;
}
"""

        // Pas de sampler passé en paramètre de fonction (contourne des bugs de pilotes Adreno anciens).
        const val FRAGMENT_SHADER = """
precision highp float;
uniform sampler2D uTexSampler;
uniform sampler2D uInk0;
uniform sampler2D uInk1;
uniform sampler2D uInk2;
uniform sampler2D uInk3;
uniform sampler2D uEdge;
uniform mat3 uF0;
uniform mat3 uF1;
uniform mat3 uF2;
uniform mat3 uF3;
uniform mat3 uB0;
uniform mat3 uB1;
uniform mat3 uB2;
uniform mat3 uB3;
uniform vec4 uR0;
uniform vec4 uR1;
uniform vec4 uR2;
uniform vec4 uR3;
// x = opacité, y = encre (1/0), zw = flou de bougé (plan du marqueur)
uniform vec4 uP0;
uniform vec4 uP1;
uniform vec4 uP2;
uniform vec4 uP3;
// x = marge remplie, y = fondu du bord, z = début de l'anneau papier, w = pas de l'anneau
uniform vec4 uG;
// x = force de l'encre, y = grain, z = graine du bruit, w = debug
uniform vec4 uH;
varying vec2 vTexSamplingCoord;

vec4 ink(int k, vec2 uv) {
  if (k == 0) return texture2D(uInk0, uv);
  if (k == 1) return texture2D(uInk1, uv);
  if (k == 2) return texture2D(uInk2, uv);
  return texture2D(uInk3, uv);
}

// Bords papier précalculés (passe 1) : ligne = couche*5 + côté (0 haut, 1 bas, 2 gauche, 3 droite,
// 4 coins), colonne = position le long du côté (0..63) ; alpha = échantillon dans l'image.
vec4 edgeAt(int k, float side, float t) {
  return texture2D(uEdge, vec2((t * 63.0 + 0.5) / 64.0, (float(k) * 5.0 + side + 0.5) / 20.0));
}
vec4 cornerAt(int k, float c) {
  return texture2D(uEdge, vec2((c + 0.5) / 64.0, (float(k) * 5.0 + 4.5) / 20.0));
}

float hash(vec2 p) {
  return fract(sin(dot(p + vec2(uH.z * 0.618, -uH.z * 0.371), vec2(12.9898, 78.233))) * 43758.547);
}

vec3 applyLayer(vec3 color, int k, mat3 F, mat3 B, vec4 R, vec4 P) {
  if (P.x <= 0.0) return color;
  vec3 q = F * vec3(vTexSamplingCoord, 1.0);
  if (q.z <= 0.0) return color;
  vec2 p = q.xy / q.z;
  float f = uG.x;
  vec3 comp = color;
  bool touched = false;
  float dist = min(min(p.x + f, 1.0 + f - p.x), min(p.y + f, 1.0 + f - p.y));
  if (dist > 0.0) {
    float a = clamp((p.x + f) / (1.0 + 2.0 * f), 0.0, 1.0);
    float b = clamp((p.y + f) / (1.0 + 2.0 * f), 0.0, 1.0);
    vec4 T4 = edgeAt(k, 0.0, a);
    vec4 B4 = edgeAt(k, 1.0, a);
    vec4 L4 = edgeAt(k, 2.0, b);
    vec4 R4 = edgeAt(k, 3.0, b);
    // Échantillon hors de l'image (marqueur coupé par le bord) : moyenne des côtés valides.
    float nv = T4.w + B4.w + L4.w + R4.w;
    vec3 fb = nv > 0.0 ? (T4.rgb * T4.w + B4.rgb * B4.w + L4.rgb * L4.w + R4.rgb * R4.w) / nv : color;
    vec3 T = mix(fb, T4.rgb, T4.w);
    vec3 Bo = mix(fb, B4.rgb, B4.w);
    vec3 L = mix(fb, L4.rgb, L4.w);
    vec3 Ri = mix(fb, R4.rgb, R4.w);
    vec4 k00 = cornerAt(k, 0.0);
    vec4 k10 = cornerAt(k, 1.0);
    vec4 k11 = cornerAt(k, 2.0);
    vec4 k01 = cornerAt(k, 3.0);
    vec3 c00 = mix(fb, k00.rgb, k00.w);
    vec3 c10 = mix(fb, k10.rgb, k10.w);
    vec3 c11 = mix(fb, k11.rgb, k11.w);
    vec3 c01 = mix(fb, k01.rgb, k01.w);
    vec3 coons = (1.0 - b) * T + b * Bo + (1.0 - a) * L + a * Ri
      - ((1.0 - a) * (1.0 - b) * c00 + a * (1.0 - b) * c10 + (1.0 - a) * b * c01 + a * b * c11);
    float g = (hash(gl_FragCoord.xy) - 0.5) * uH.y;
    comp = mix(comp, coons + vec3(g), smoothstep(0.0, uG.y, dist));
    touched = true;
  }
  if (P.y > 0.0) {
    vec2 uv = (p - R.xy) / R.zw;
    if (uv.x > -0.3 && uv.x < 1.3 && uv.y > -0.3 && uv.y < 1.3) {
      vec2 blur = P.zw / R.zw;
      vec4 acc = vec4(0.0);
      if (dot(blur, blur) < 1.0e-5) {
        // Pas de bougé notable (cas courant) : une seule lecture.
        float inside = step(0.0, uv.x) * step(uv.x, 1.0) * step(0.0, uv.y) * step(uv.y, 1.0);
        acc = ink(k, clamp(uv, 0.0, 1.0)) * inside;
      } else {
        for (int t = 0; t < 5; t++) {
          vec2 u = uv + blur * (float(t) * 0.25 - 0.5);
          float inside = step(0.0, u.x) * step(u.x, 1.0) * step(0.0, u.y) * step(u.y, 1.0);
          acc += ink(k, clamp(u, 0.0, 1.0)) * inside;
        }
        acc *= 0.2;
      }
      if (acc.a > 0.0) {
        // Texture prémultipliée : encre en mode produit sur le papier réel.
        comp *= vec3(1.0) - uH.x * (vec3(acc.a) - acc.rgb);
        touched = true;
      }
    }
  }
  vec3 res = touched ? mix(color, clamp(comp, 0.0, 1.0), P.x) : color;
  if (uH.w > 0.5) {
    float edge = min(min(abs(p.x), abs(1.0 - p.x)), min(abs(p.y), abs(1.0 - p.y)));
    bool inMarker = p.x > -0.02 && p.x < 1.02 && p.y > -0.02 && p.y < 1.02;
    if (inMarker && edge < 0.015) res = vec3(0.0, 1.0, 0.0);
    if (abs(dist) < 0.01) res = vec3(1.0, 0.0, 0.0);
  }
  return res;
}

void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  vec3 rgb = c.rgb;
  rgb = applyLayer(rgb, 0, uF0, uB0, uR0, uP0);
  rgb = applyLayer(rgb, 1, uF1, uB1, uR1, uP1);
  rgb = applyLayer(rgb, 2, uF2, uB2, uR2, uP2);
  rgb = applyLayer(rgb, 3, uF3, uB3, uR3, uP3);
  gl_FragColor = vec4(rgb, c.a);
}
"""
    }
}
