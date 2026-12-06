package com.sarotech.lteditor.editor

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig as JavaxEglConfig
import javax.microedition.khronos.opengles.GL10

class EditorGlRenderer : GLSurfaceView.Renderer {

    @Volatile var params: EditParams = EditParams()
    @Volatile var showOriginal: Boolean = false

    private var pendingPhoto: Bitmap? = null
    private var pendingMask: Bitmap? = null
    private var photoWidth = 1
    private var photoHeight = 1
    private var viewWidth = 1
    private var viewHeight = 1

    private var program = 0
    private var photoTexId = 0
    private var maskTexId = 0
    private var hasMask = false

    private val vertexBuffer: FloatBuffer = ByteBuffer.allocateDirect(16 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(
                -1f, -1f, 0f, 1f,
                 1f, -1f, 1f, 1f,
                -1f,  1f, 0f, 0f,
                 1f,  1f, 1f, 0f
            ))
            position(0)
        }

    fun setBitmaps(photo: Bitmap, mask: Bitmap?) {
        pendingPhoto = photo
        pendingMask = mask
        photoWidth = photo.width
        photoHeight = photo.height
    }

    override fun onSurfaceCreated(gl: GL10?, config: JavaxEglConfig?) {
        GLES30.glClearColor(0.04f, 0.04f, 0.05f, 1f)
        program = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        photoTexId = createTexture()
        maskTexId = createTexture()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewWidth = width.coerceAtLeast(1)
        viewHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewWidth, viewHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        pendingPhoto?.let { bmp ->
            uploadBitmap(photoTexId, bmp)
            pendingPhoto = null
        }
        pendingMask?.let { m ->
            uploadBitmap(maskTexId, m)
            hasMask = true
            pendingMask = null
        }

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        drawPass(viewWidth, viewHeight, flipY = false, allowOverlay = true)
    }

    private fun drawPass(targetW: Int, targetH: Int, flipY: Boolean, allowOverlay: Boolean) {
        GLES30.glUseProgram(program)

        val p = params
        val rotated = (p.rotationDegrees % 180 != 0)
        val effW = if (rotated) photoHeight.toFloat() else photoWidth.toFloat()
        val effH = if (rotated) photoWidth.toFloat() else photoHeight.toFloat()
        val imgAspect = effW / effH
        val viewAspect = targetW.toFloat() / targetH.toFloat()

        var scaleX = 1f
        var scaleY = 1f
        if (imgAspect > viewAspect) {
            scaleY = viewAspect / imgAspect
        } else {
            scaleX = imgAspect / viewAspect
        }
        if (flipY) scaleY = -scaleY

        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uScale"), scaleX, scaleY)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uRotation"), p.rotationDegrees)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uFlipH"), if (p.flipHorizontal) 1 else 0)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uTexelSize"), 1f / photoWidth, 1f / photoHeight)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uAspect"), photoWidth.toFloat() / photoHeight.toFloat())
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uShowOriginal"), if (showOriginal) 1 else 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uHasAiMask"), if (hasMask) 1 else 0)

        // Global adjustments
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uGcamHdr"), p.gcamHdr)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uAmbiance"), p.ambiance)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uExposure"), p.exposure)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uContrast"), p.contrast)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uHighlights"), p.highlights)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uShadows"), p.shadows)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uWhites"), p.whites)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uBlacks"), p.blacks)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uWarmth"), p.warmth)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uTint"), p.tint)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uSaturation"), p.saturation)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uVibrance"), p.vibrance)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uPop"), p.popStructure)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uVignette"), p.vignette)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uGrain"), p.grain)

        // Enhanced Pro DSLR Portrait uniforms
        val blurStrength = if (p.portraitEnabled && hasMask) {
            // Non-linear realistic aperture curve from f/1.2 (max) to f/16.0 (min)
            val norm = ((16.0f - p.apertureFStop) / 14.8f).coerceIn(0f, 1f)
            norm * norm
        } else 0f
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uBlurStrength"), blurStrength)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uBokehShape"), p.bokehShape)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uBokehHighlight"), p.bokehHighlight)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uBokehVibrance"), p.bokehVibrance)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uEdgeRefine"), p.edgeRefine)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uDepthFalloff"), p.depthFalloff)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uSubjectRelight"), if (p.portraitEnabled && hasMask) p.subjectRelight else 0f)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uBgDimming"), if (p.portraitEnabled && hasMask) p.bgDimming else 0f)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uInvertFocus"), if (p.invertFocus) 1 else 0)

        // Lightroom Offline 3-Layer Masking uniforms
        val mTypes = IntArray(3)
        val mGeom = FloatArray(12)  // centerX, centerY, radiusX, radiusY per mask
        val mOpt = FloatArray(12)   // angleRad, feather, invert, unused
        val mLight = FloatArray(12) // exposure, contrast, highlights, shadows
        val mColor = FloatArray(12) // warmth, tint, saturation, clarity

        for (i in 0 until 3) {
            val m = p.masks.getOrElse(i) { MaskLayer() }
            mTypes[i] = m.type
            mGeom[i * 4 + 0] = m.centerX
            mGeom[i * 4 + 1] = m.centerY
            mGeom[i * 4 + 2] = m.radiusX.coerceAtLeast(0.02f)
            mGeom[i * 4 + 3] = m.radiusY.coerceAtLeast(0.02f)

            mOpt[i * 4 + 0] = Math.toRadians(m.angleDeg.toDouble()).toFloat()
            mOpt[i * 4 + 1] = m.feather.coerceIn(0.02f, 1.0f)
            mOpt[i * 4 + 2] = if (m.invert) 1f else 0f
            mOpt[i * 4 + 3] = 0f

            mLight[i * 4 + 0] = m.exposure
            mLight[i * 4 + 1] = m.contrast
            mLight[i * 4 + 2] = m.highlights
            mLight[i * 4 + 3] = m.shadows

            mColor[i * 4 + 0] = m.warmth
            mColor[i * 4 + 1] = m.tint
            mColor[i * 4 + 2] = m.saturation
            mColor[i * 4 + 3] = m.clarity
        }

        GLES30.glUniform1iv(GLES30.glGetUniformLocation(program, "uMaskType"), 3, mTypes, 0)
        GLES30.glUniform4fv(GLES30.glGetUniformLocation(program, "uMaskGeom"), 3, mGeom, 0)
        GLES30.glUniform4fv(GLES30.glGetUniformLocation(program, "uMaskOpt"), 3, mOpt, 0)
        GLES30.glUniform4fv(GLES30.glGetUniformLocation(program, "uMaskLight"), 3, mLight, 0)
        GLES30.glUniform4fv(GLES30.glGetUniformLocation(program, "uMaskColor"), 3, mColor, 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uActiveMaskIdx"), p.activeMaskIndex)
        GLES30.glUniform1i(
            GLES30.glGetUniformLocation(program, "uShowMaskOverlay"),
            if (allowOverlay && p.showMaskOverlay) 1 else 0
        )

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, photoTexId)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uPhoto"), 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, maskTexId)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uMask"), 1)

        vertexBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer)

        vertexBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    fun exportFullResBitmap(fullPhoto: Bitmap, fullMask: Bitmap?, editParams: EditParams): Bitmap {
        val rotated = (editParams.rotationDegrees % 180 != 0)
        val outW = if (rotated) fullPhoto.height else fullPhoto.width
        val outH = if (rotated) fullPhoto.width else fullPhoto.height

        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(display, version, 0, version, 1)

        val attribList = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x0040,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(display, attribList, 0, configs, 0, 1, numConfigs, 0)

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)

        val pbufferAttribs = intArrayOf(EGL14.EGL_WIDTH, outW, EGL14.EGL_HEIGHT, outH, EGL14.EGL_NONE)
        val surface = EGL14.eglCreatePbufferSurface(display, configs[0], pbufferAttribs, 0)
        EGL14.eglMakeCurrent(display, surface, surface, context)

        val tempRenderer = EditorGlRenderer().apply {
            params = editParams.deepCopy()
            showOriginal = false
            photoWidth = fullPhoto.width
            photoHeight = fullPhoto.height
            program = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            photoTexId = createTexture()
            maskTexId = createTexture()
            uploadBitmap(photoTexId, fullPhoto)
            if (fullMask != null) {
                uploadBitmap(maskTexId, fullMask)
                hasMask = true
            }
        }

        GLES30.glViewport(0, 0, outW, outH)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        tempRenderer.drawPass(outW, outH, flipY = true, allowOverlay = false)
        GLES30.glFinish()

        val pixelBuffer = ByteBuffer.allocateDirect(outW * outH * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(0, 0, outW, outH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixelBuffer)
        pixelBuffer.rewind()

        val result = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        result.copyPixelsFromBuffer(pixelBuffer)

        GLES30.glDeleteTextures(2, intArrayOf(tempRenderer.photoTexId, tempRenderer.maskTexId), 0)
        GLES30.glDeleteProgram(tempRenderer.program)
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)

        return result
    }

    private fun createTexture(): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun uploadBitmap(texId: Int, bmp: Bitmap) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
    }

    private fun buildProgram(vs: String, fs: String): Int {
        val vShader = compileShader(GLES30.GL_VERTEX_SHADER, vs)
        val fShader = compileShader(GLES30.GL_FRAGMENT_SHADER, fs)
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vShader)
        GLES30.glAttachShader(prog, fShader)
        GLES30.glLinkProgram(prog)
        GLES30.glDeleteShader(vShader)
        GLES30.glDeleteShader(fShader)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        return shader
    }

    companion object {
        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
uniform vec2 uScale;
uniform int uRotation;
uniform int uFlipH;
out vec2 vUv;
void main() {
    vec2 uv = aUv - 0.5;
    if (uFlipH == 1) uv.x = -uv.x;
    if (uRotation == 90) {
        uv = vec2(uv.y, -uv.x);
    } else if (uRotation == 180) {
        uv = vec2(-uv.x, -uv.y);
    } else if (uRotation == 270) {
        uv = vec2(-uv.y, uv.x);
    }
    vUv = uv + 0.5;
    gl_Position = vec4(aPos * uScale, 0.0, 1.0);
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uPhoto;
uniform sampler2D uMask;
uniform vec2 uTexelSize;
uniform float uAspect;
uniform int uShowOriginal;
uniform int uHasAiMask;

uniform float uGcamHdr;
uniform float uAmbiance;
uniform float uExposure;
uniform float uContrast;
uniform float uHighlights;
uniform float uShadows;
uniform float uWhites;
uniform float uBlacks;
uniform float uWarmth;
uniform float uTint;
uniform float uSaturation;
uniform float uVibrance;
uniform float uPop;
uniform float uVignette;
uniform float uGrain;

// Enhanced Pro DSLR Portrait uniforms
uniform float uBlurStrength;
uniform int uBokehShape;
uniform float uBokehHighlight;
uniform float uBokehVibrance;
uniform float uEdgeRefine;
uniform float uDepthFalloff;
uniform float uSubjectRelight;
uniform float uBgDimming;
uniform int uInvertFocus;

// Lightroom Offline 3-Layer Masking uniforms
uniform int uMaskType[3];
uniform vec4 uMaskGeom[3];
uniform vec4 uMaskOpt[3];
uniform vec4 uMaskLight[3];
uniform vec4 uMaskColor[3];
uniform int uActiveMaskIdx;
uniform int uShowMaskOverlay;

float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

// Multi-Scale Edge-to-Edge Guided Mask Refinement (clean hair & shoulder cutout)
float refinedAiMask(vec2 uv) {
    if (uHasAiMask == 0) return 0.0;
    float centerM = texture(uMask, uv).r;
    if (uEdgeRefine <= 0.01) return centerM;

    vec3 centerCol = texture(uPhoto, uv).rgb;
    float sumM = centerM * 1.5;
    float sumW = 1.5;
    float sigma = 12.0 + uEdgeRefine * 22.0;

    // Two concentric scales for crisp edge locking without halo
    for (int scale = 1; scale <= 2; scale++) {
        vec2 stepUv = uTexelSize * (float(scale) * 2.0);
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                if (x == 0 && y == 0) continue;
                vec2 off = vec2(float(x), float(y)) * stepUv;
                vec3 nCol = texture(uPhoto, uv + off).rgb;
                float nMask = texture(uMask, uv + off).r;
                float colorDist = length(nCol - centerCol);
                float w = exp(-colorDist * sigma) / float(scale);
                sumM += nMask * w;
                sumW += w;
            }
        }
    }
    float guided = sumM / sumW;
    return smoothstep(0.28, 0.72, guided);
}

// Pro DSLR Optical Bokeh (Golden-Angle Fibonacci Disk Sampling — 32 taps, silky smooth)
vec3 applyProDslrPortrait(vec2 uv, vec3 baseCol, float fgMask) {
    float bgFactor = (uInvertFocus == 1) ? fgMask : (1.0 - fgMask);

    // Realistic progressive lens depth gradient
    float depthGrad = mix(1.0, clamp(1.42 - uv.y * 0.78, 0.38, 1.42), uDepthFalloff);
    float radius = uBlurStrength * bgFactor * depthGrad * 24.0;

    vec3 outCol = baseCol;
    if (radius >= 0.35) {
        vec3 acc = vec3(0.0);
        float totalW = 0.0;
        const int SAMPLES = 32;
        const float GOLDEN_ANGLE = 2.39996323;

        for (int i = 0; i < SAMPLES; i++) {
            float fi = float(i) + 0.5;
            float r = sqrt(fi / float(SAMPLES));
            float angle = fi * GOLDEN_ANGLE;
            vec2 dir = vec2(cos(angle), sin(angle));

            if (uBokehShape == 1) {
                // Swirly Biotar Vintage
                vec2 fc = uv - 0.5;
                float sw = length(fc) * 1.9;
                dir = mat2(cos(sw), -sin(sw), sin(sw), cos(sw)) * vec2(dir.x * 1.32, dir.y * 0.72);
            } else if (uBokehShape == 2) {
                // Hexagonal 6-Blade Aperture
                float hex = cos(0.523598) / cos(mod(angle, 1.047197) - 0.523598);
                dir *= clamp(hex, 0.82, 1.16);
            } else if (uBokehShape == 3) {
                // Cinematic Anamorphic Flare (2x vertical oval)
                dir = vec2(dir.x * 0.50, dir.y * 1.75);
            } else if (uBokehShape == 5) {
                // Cat's Eye Mechanical Vignetting
                vec2 fc = uv - 0.5;
                float squeeze = 1.0 - clamp(length(fc) * 0.85, 0.0, 0.45);
                dir.x *= squeeze;
            }

            vec2 sUv = clamp(uv + dir * (r * radius) * uTexelSize, 0.001, 0.999);
            float sFg = texture(uMask, sUv).r;
            float sBg = (uInvertFocus == 1) ? sFg : (1.0 - sFg);

            // Halo-free foreground color bleed guard
            float bleedGuard = mix(0.06, 1.0, smoothstep(0.15, 0.75, sBg));
            vec3 sCol = texture(uPhoto, sUv).rgb;

            // Specular highlight bloom (creamy DSLR light orbs)
            float lum = luma(sCol);
            float spec = pow(smoothstep(0.58, 1.0, lum), 1.6) * uBokehHighlight * 4.5;
            float ringW = (uBokehShape == 4) ? mix(0.35, 2.6, r * r) : (1.15 - r * 0.25);
            float w = bleedGuard * (1.0 + spec) * ringW;

            acc += sCol * w;
            totalW += w;
        }

        vec3 blurred = (totalW > 0.001) ? (acc / totalW) : baseCol;
        // Subtle bokeh color richness
        blurred = mix(vec3(luma(blurred)), blurred, 1.0 + uBokehVibrance);
        outCol = mix(baseCol, blurred, smoothstep(0.06, 0.58, bgFactor));
    }

    // Studio Subject Relight & Background Dimming
    float subFactor = (uInvertFocus == 1) ? (1.0 - fgMask) : fgMask;
    if (abs(uSubjectRelight) > 0.005) {
        outCol += outCol * (uSubjectRelight * 0.45 * subFactor);
    }
    if (uBgDimming > 0.005) {
        outCol *= (1.0 - uBgDimming * 0.55 * bgFactor);
    }

    return clamp(outCol, 0.0, 1.0);
}

// Compute mask weight (0..1) for Lightroom Manual Mask Layer i
float evalMaskLayer(int i, vec2 uv, float aiFgMask) {
    int t = uMaskType[i];
    if (t == 0) return 0.0;

    float m = 0.0;
    vec4 g = uMaskGeom[i]; // cx, cy, rx, ry
    vec4 o = uMaskOpt[i];  // angleRad, feather, invert

    if (t == 1) {
        // Radial Gradient (Elliptical / Circular)
        vec2 d = (uv - g.xy) / max(g.zw, vec2(0.02));
        float dist = length(d);
        float inner = max(0.0, 1.0 - o.y);
        m = 1.0 - smoothstep(inner, 1.0 + o.y * 0.35, dist);
    } else if (t == 2) {
        // Linear Gradient (Top-down, Bottom-up, or any angle)
        vec2 dir = vec2(cos(o.x), sin(o.x));
        float proj = dot(uv - g.xy, dir);
        float halfSpan = max(0.04, g.z * (0.4 + o.y * 1.2));
        m = smoothstep(halfSpan, -halfSpan, proj);
    } else if (t == 3) {
        // AI Subject Mask
        m = aiFgMask;
    } else if (t == 4) {
        // AI Background Mask
        m = 1.0 - aiFgMask;
    }

    if (o.z > 0.5) m = 1.0 - m;
    return clamp(m, 0.0, 1.0);
}

// Apply Lightroom Local Color & Light Grading for a single mask layer
vec3 applyLocalMaskGrade(vec3 col, vec3 detail, int i, float weight) {
    if (weight <= 0.002) return col;
    vec4 l = uMaskLight[i]; // exposure, contrast, highlights, shadows
    vec4 c = uMaskColor[i]; // warmth, tint, saturation, clarity

    vec3 graded = col;
    graded *= pow(2.0, l.x);

    float lum = luma(graded);
    graded += l.w * 0.38 * pow(1.0 - clamp(lum, 0.0, 1.0), 2.0);
    graded += l.z * 0.38 * pow(clamp(lum, 0.0, 1.0), 2.0);
    graded = (graded - 0.5) * (1.0 + l.y) + 0.5;

    graded.r += c.x * 0.16;
    graded.b -= c.x * 0.16;
    graded.g += c.y * 0.14;
    graded = mix(vec3(luma(graded)), graded, 1.0 + c.z);
    graded += detail * (c.w * 0.90);

    return mix(col, clamp(graded, 0.0, 1.0), weight);
}

// GCam HDR+ Local Contrast & Tone Mapping
vec3 applyGcamHdr(vec2 uv, vec3 col, out vec3 outDetail) {
    vec2 off = uTexelSize * 2.2;
    vec3 blur = (
        texture(uPhoto, uv + vec2(off.x, 0.0)).rgb +
        texture(uPhoto, uv - vec2(off.x, 0.0)).rgb +
        texture(uPhoto, uv + vec2(0.0, off.y)).rgb +
        texture(uPhoto, uv - vec2(0.0, off.y)).rgb
    ) * 0.25;
    outDetail = col - blur;

    if (uGcamHdr > 0.01) {
        float y = luma(col);
        col = col + pow(1.0 - y, 2.4) * uGcamHdr * 0.42 - smoothstep(0.65, 1.0, y) * uGcamHdr * 0.22;
        col += outDetail * (uGcamHdr * 0.45);
        col = mix(col, col * col * (3.0 - 2.0 * col), uGcamHdr * 0.18);
    }
    if (uPop > 0.01) {
        col += outDetail * (uPop * 0.85);
    }
    return clamp(col, 0.0, 1.0);
}

void main() {
    vec3 col = texture(uPhoto, vUv).rgb;
    if (uShowOriginal == 1) {
        fragColor = vec4(col, 1.0);
        return;
    }

    // Pre-compute refined AI mask once if needed by Portrait or AI Masking
    bool needsAi = (uBlurStrength > 0.01 || abs(uSubjectRelight) > 0.005 || uBgDimming > 0.005 ||
                    uMaskType[0] >= 3 || uMaskType[1] >= 3 || uMaskType[2] >= 3);
    float aiFg = needsAi ? refinedAiMask(vUv) : 0.0;

    // 1. Pro DSLR Portrait Engine
    if (uBlurStrength > 0.01 || abs(uSubjectRelight) > 0.005 || uBgDimming > 0.005) {
        col = applyProDslrPortrait(vUv, col, aiFg);
    }

    // 2. GCam HDR+ & Global Clarity
    vec3 detail;
    col = applyGcamHdr(vUv, col, detail);

    // 3. Global Light & Color Controls
    col *= pow(2.0, uExposure);

    if (abs(uAmbiance) > 0.005) {
        float y = luma(col);
        float midMask = 1.0 - abs(y * 2.0 - 1.0);
        col += vec3(uAmbiance * 0.16 * midMask);
        col = mix(vec3(luma(col)), col, 1.0 + uAmbiance * 0.28);
    }

    float lum = luma(col);
    col += uShadows * 0.35 * pow(1.0 - clamp(lum, 0.0, 1.0), 2.0);
    col += uHighlights * 0.35 * pow(clamp(lum, 0.0, 1.0), 2.0);
    col += uWhites * 0.25 * smoothstep(0.6, 1.0, lum);
    col += uBlacks * 0.25 * (1.0 - smoothstep(0.0, 0.35, lum));
    col = (col - 0.5) * (1.0 + uContrast) + 0.5;
    col.r += uWarmth * 0.14;
    col.b -= uWarmth * 0.14;
    col.g += uTint * 0.12;

    float sat = max(col.r, max(col.g, col.b)) - min(col.r, min(col.g, col.b));
    col = mix(vec3(luma(col)), col, 1.0 + uSaturation + (1.0 - sat) * uVibrance);

    // 4. Lightroom Offline 3-Layer Masking Engine
    float activeOverlayWeight = 0.0;
    for (int i = 0; i < 3; i++) {
        if (uMaskType[i] > 0) {
            float mw = evalMaskLayer(i, vUv, aiFg);
            col = applyLocalMaskGrade(col, detail, i, mw);
            if (i == uActiveMaskIdx) activeOverlayWeight = mw;
        }
    }

    // 5. Global Vignette & Film Grain
    if (uVignette > 0.01) {
        float dist = distance(vUv, vec2(0.5));
        col *= smoothstep(0.95, 0.35, dist * (0.85 + uVignette * 0.7));
    }
    if (uGrain > 0.01) {
        col += vec3((hash12(vUv * 800.0) - 0.5) * uGrain * 0.22);
    }

    // 6. Optional Lightroom Red Mask Overlay (Preview Only)
    if (uShowMaskOverlay == 1 && activeOverlayWeight > 0.01) {
        col = mix(col, vec3(1.0, 0.12, 0.18), activeOverlayWeight * 0.45);
    }

    fragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
"""
    }
}
