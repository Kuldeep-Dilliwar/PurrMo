package com.example.engine

/**
 * Pure OpenGL ES 3.00 (plus ESSL 1.00 external-OES fallback) shaders powering PurrMo's
 * 100% Pure GPU Zero-Copy Optical-Flow & Bidirectional Warping pipeline.
 */
internal object ZeroCopyGpuShaders {

    const val FULLSCREEN_VERT = """#version 300 es
in vec2 aPos;
in vec2 aTex;
out vec2 vTex;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vTex = aTex;
}
"""

    const val OES_INGEST_VERT_ESSL3 = """#version 300 es
in vec2 aPos;
in vec2 aTex;
uniform mat4 uStMatrix;
out vec2 vTex;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vTex = (uStMatrix * vec4(aTex, 0.0, 1.0)).xy;
}
"""

    const val OES_INGEST_FRAG_ESSL3 = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
uniform samplerExternalOES uOesTex;
in vec2 vTex;
out vec4 outColor;
void main() {
    outColor = texture(uOesTex, clamp(vTex, vec2(0.0), vec2(1.0)));
}
"""

    const val OES_INGEST_VERT_ESSL1 = """#version 100
attribute vec2 aPos;
attribute vec2 aTex;
uniform mat4 uStMatrix;
varying vec2 vTex;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vTex = (uStMatrix * vec4(aTex, 0.0, 1.0)).xy;
}
"""

    const val OES_INGEST_FRAG_ESSL1 = """#version 100
#extension GL_OES_EGL_image_external : require
precision mediump float;
uniform samplerExternalOES uOesTex;
varying vec2 vTex;
void main() {
    gl_FragColor = texture2D(uOesTex, clamp(vTex, vec2(0.0), vec2(1.0)));
}
"""

    /**
     * Extracts anti-aliased ITU-R BT.709 / BT.601 luma from a full-resolution RGBA8 frame
     * texture into pyramid base level L0 (GL_R8).
     */
    const val LUMA_EXTRACT_FRAG = """#version 300 es
precision mediump float;
uniform sampler2D uFrameTex;
uniform vec2 uHalfTexel;
uniform float uUseBt709;
in vec2 vTex;
out vec4 outColor;
void main() {
    vec3 c0 = texture(uFrameTex, vTex + vec2(-uHalfTexel.x, -uHalfTexel.y)).rgb;
    vec3 c1 = texture(uFrameTex, vTex + vec2( uHalfTexel.x, -uHalfTexel.y)).rgb;
    vec3 c2 = texture(uFrameTex, vTex + vec2(-uHalfTexel.x,  uHalfTexel.y)).rgb;
    vec3 c3 = texture(uFrameTex, vTex + vec2( uHalfTexel.x,  uHalfTexel.y)).rgb;
    vec3 avg = 0.25 * (c0 + c1 + c2 + c3);
    vec3 weights = (uUseBt709 > 0.5)
        ? vec3(0.2126, 0.7152, 0.0722)
        : vec3(0.2990, 0.5870, 0.1140);
    float y = dot(avg, weights);
    outColor = vec4(y, y, y, 1.0);
}
"""

    /**
     * 4-tap bilinear Gaussian-box 2x downsample for building the on-GPU luma pyramid.
     */
    const val PYRAMID_DOWNSAMPLE_FRAG = """#version 300 es
precision mediump float;
uniform sampler2D uSrcLuma;
uniform vec2 uSrcTexel;
in vec2 vTex;
out vec4 outColor;
void main() {
    float l0 = texture(uSrcLuma, vTex + vec2(-uSrcTexel.x * 0.5, -uSrcTexel.y * 0.5)).r;
    float l1 = texture(uSrcLuma, vTex + vec2( uSrcTexel.x * 0.5, -uSrcTexel.y * 0.5)).r;
    float l2 = texture(uSrcLuma, vTex + vec2(-uSrcTexel.x * 0.5,  uSrcTexel.y * 0.5)).r;
    float l3 = texture(uSrcLuma, vTex + vec2( uSrcTexel.x * 0.5,  uSrcTexel.y * 0.5)).r;
    float y = 0.25 * (l0 + l1 + l2 + l3);
    outColor = vec4(y, y, y, 1.0);
}
"""

    /**
     * Parallel GPU 5x5 Gaussian-weighted symmetric Lucas-Kanade / Gauss-Newton optical flow
     * refinement pass. Supports both native RG16F half-float FBOs and universal core RGBA8
     * normalized FBOs seamlessly.
     */
    const val OPTICAL_FLOW_LK_FRAG = """#version 300 es
precision highp float;
uniform sampler2D uPrevLuma;
uniform sampler2D uCurrLuma;
uniform sampler2D uFlowIn;
uniform vec2 uTexelSize;
uniform float uFlowScale;
uniform float uMaxFlowPx;
uniform float uPrevMaxFlowPx;
uniform float uPackedMode;
in vec2 vTex;
out vec4 outColor;

vec2 decodeFlow(vec4 raw) {
    if (uPackedMode > 0.5) {
        return (raw.rg * 2.0 - 1.0) * uPrevMaxFlowPx;
    }
    return raw.rg;
}

vec4 encodeFlow(vec2 flow) {
    if (uPackedMode > 0.5) {
        vec2 n = clamp((flow / max(uMaxFlowPx, 1.0)) * 0.5 + 0.5, 0.0, 1.0);
        return vec4(n.x, n.y, 0.5, 1.0);
    }
    return vec4(flow.x, flow.y, 0.0, 1.0);
}

void main() {
    vec2 flow = (uFlowScale > 0.001)
        ? decodeFlow(texture(uFlowIn, vTex)) * uFlowScale
        : vec2(0.0);

    float sxx = 0.0;
    float syy = 0.0;
    float sxy = 0.0;
    float sxt = 0.0;
    float syt = 0.0;

    vec2 dxStep = vec2(uTexelSize.x, 0.0);
    vec2 dyStep = vec2(0.0, uTexelSize.y);

    for (int oy = -2; oy <= 2; oy++) {
        float wy = (oy == 0) ? 1.0 : ((oy == -1 || oy == 1) ? 0.72 : 0.35);
        for (int ox = -2; ox <= 2; ox++) {
            float wx = (ox == 0) ? 1.0 : ((ox == -1 || ox == 1) ? 0.72 : 0.35);
            float w = wx * wy;

            vec2 p = clamp(vTex + vec2(float(ox), float(oy)) * uTexelSize, vec2(0.0), vec2(1.0));
            vec2 q = clamp(p + flow * uTexelSize, vec2(0.0), vec2(1.0));

            float iPrev = texture(uPrevLuma, p).r;
            float iCurr = texture(uCurrLuma, q).r;

            float ixPrev = texture(uPrevLuma, p + dxStep).r - texture(uPrevLuma, p - dxStep).r;
            float iyPrev = texture(uPrevLuma, p + dyStep).r - texture(uPrevLuma, p - dyStep).r;
            float ixCurr = texture(uCurrLuma, q + dxStep).r - texture(uCurrLuma, q - dxStep).r;
            float iyCurr = texture(uCurrLuma, q + dyStep).r - texture(uCurrLuma, q - dyStep).r;

            float ix = 0.25 * (ixPrev + ixCurr);
            float iy = 0.25 * (iyPrev + iyCurr);
            float it = iCurr - iPrev;

            sxx += w * ix * ix;
            syy += w * iy * iy;
            sxy += w * ix * iy;
            sxt += w * ix * it;
            syt += w * iy * it;
        }
    }

    float reg = 0.0028;
    float a = sxx + reg;
    float c = syy + reg;
    float b = sxy;
    float det = a * c - b * b;

    if (det > 1e-6) {
        float du = -(c * sxt - b * syt) / det;
        float dv = -(a * syt - b * sxt) / det;
        vec2 delta = clamp(vec2(du, dv), vec2(-2.5), vec2(2.5));
        flow = clamp(flow + delta, vec2(-uMaxFlowPx), vec2(uMaxFlowPx));
    }

    outColor = encodeFlow(flow);
}
"""

    /**
     * 3x3 luma-guided bilateral flow smoothing pass that eliminates flat-region noise while
     * preserving crisp foreground/subject motion boundaries.
     */
    const val FLOW_BILATERAL_SMOOTH_FRAG = """#version 300 es
precision highp float;
uniform sampler2D uFlowIn;
uniform sampler2D uGuideLuma;
uniform vec2 uTexelSize;
uniform float uMaxFlowPx;
uniform float uPackedMode;
in vec2 vTex;
out vec4 outColor;

vec2 decodeFlow(vec4 raw) {
    if (uPackedMode > 0.5) {
        return (raw.rg * 2.0 - 1.0) * uMaxFlowPx;
    }
    return raw.rg;
}

vec4 encodeFlow(vec2 flow) {
    if (uPackedMode > 0.5) {
        vec2 n = clamp((flow / max(uMaxFlowPx, 1.0)) * 0.5 + 0.5, 0.0, 1.0);
        return vec4(n.x, n.y, 0.5, 1.0);
    }
    return vec4(flow.x, flow.y, 0.0, 1.0);
}

void main() {
    float centerLuma = texture(uGuideLuma, vTex).r;
    vec2 centerFlow = decodeFlow(texture(uFlowIn, vTex));

    vec2 accFlow = vec2(0.0);
    float accWeight = 0.0;

    for (int oy = -1; oy <= 1; oy++) {
        for (int ox = -1; ox <= 1; ox++) {
            vec2 sp = clamp(vTex + vec2(float(ox), float(oy)) * uTexelSize, vec2(0.0), vec2(1.0));
            float spatialW = (ox == 0 && oy == 0) ? 1.5 : ((ox == 0 || oy == 0) ? 1.0 : 0.65);
            float dl = texture(uGuideLuma, sp).r - centerLuma;
            float rangeW = exp(-(dl * dl) * 42.0);
            vec2 sampleFlow = decodeFlow(texture(uFlowIn, sp));
            float flowDiff = length(sampleFlow - centerFlow);
            float outlierW = 1.0 / (1.0 + flowDiff * 0.15);
            float w = spatialW * rangeW * outlierW;
            accFlow += sampleFlow * w;
            accWeight += w;
        }
    }

    vec2 smoothed = (accWeight > 1e-5) ? (accFlow / accWeight) : centerFlow;
    outColor = encodeFlow(clamp(smoothed, vec2(-uMaxFlowPx), vec2(uMaxFlowPx)));
}
"""

    /**
     * Occlusion-aware bidirectional GPU optical-flow warping shader rendering full-resolution
     * interpolated frames directly onto the MediaCodec encoder Surface.
     */
    const val BIDIRECTIONAL_WARP_FRAG = """#version 300 es
precision highp float;
uniform sampler2D uPrevFrame;
uniform sampler2D uCurrFrame;
uniform sampler2D uFlowTex;
uniform vec2 uFlowGridSize;
uniform float uMaxFlowPx;
uniform float uPackedMode;
uniform float uT;
in vec2 vTex;
out vec4 outColor;

vec2 decodeFlowPx(vec4 raw) {
    if (uPackedMode > 0.5) {
        return (raw.rg * 2.0 - 1.0) * uMaxFlowPx;
    }
    return raw.rg;
}

void main() {
    if (uT <= 0.001) {
        outColor = vec4(texture(uPrevFrame, vTex).rgb, 1.0);
        return;
    }
    if (uT >= 0.999) {
        outColor = vec4(texture(uCurrFrame, vTex).rgb, 1.0);
        return;
    }

    vec2 flowPx = decodeFlowPx(texture(uFlowTex, vTex));
    vec2 flowUv = flowPx / max(uFlowGridSize, vec2(1.0));

    vec2 uv0 = clamp(vTex - flowUv * uT, vec2(0.0), vec2(1.0));
    vec2 uv1 = clamp(vTex + flowUv * (1.0 - uT), vec2(0.0), vec2(1.0));

    vec3 c0 = texture(uPrevFrame, uv0).rgb;
    vec3 c1 = texture(uCurrFrame, uv1).rgb;

    // Occlusion-aware consistency weighting: smoothly shifts weight toward the closer frame
    // when foreground/background disocclusion creates a large forward-backward color mismatch.
    float mismatch = length(c0 - c1);
    float occlConfidence = smoothstep(0.18, 0.55, mismatch);
    float closerBias = (uT < 0.5) ? 0.0 : 1.0;
    float blendT = mix(uT, closerBias, occlConfidence * 0.55);

    outColor = vec4(mix(c0, c1, blendT), 1.0);
}
"""
}
