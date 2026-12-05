#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D PrevSampler;
uniform sampler2D GlowSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform HandGlowConfig {
    vec4 GlowColor;
    vec2 InTexel;
    vec2 BlurDir;
    vec2 Shift;
    float ClearDepth;
    float Radius;
    float Intensity;
    float Emit;
    float Decay;
    float Time;
};

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

// Hand silhouette: vanilla clears the depth buffer right before rendering the first-person
// hand, so any depth that differs from the clear value belongs to the hand / held item.
float handMask(vec2 uv) {
    float d = texture(DepthSampler, uv).r;
    return abs(d - ClearDepth) > 0.0000005 ? 1.0 : 0.0;
}

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash12(i);
    float b = hash12(i + vec2(1.0, 0.0));
    float c = hash12(i + vec2(0.0, 1.0));
    float d = hash12(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float prevAt(vec2 uv) {
    if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) {
        return 0.0;
    }
    return texture(PrevSampler, uv).r;
}

// Pass 3: screen-space smoke feedback buffer.
// Advects the previous frame (camera-lag shift + rise + curl-ish swirl), diffuses, decays,
// then emits new wisps only from the narrow band right outside the hand contour.
void main() {
    vec2 uv = texCoord;
    float n1 = vnoise(uv * 7.0 + vec2(0.0, Time * 0.35));
    float n2 = vnoise(uv * 7.0 + vec2(5.2, -Time * 0.30));
    vec2 swirl = (vec2(n1, n2) - 0.5) * InTexel * 2.4;
    vec2 src = uv + Shift + swirl;

    float c = prevAt(src);
    float l = prevAt(src - vec2(InTexel.x, 0.0));
    float r = prevAt(src + vec2(InTexel.x, 0.0));
    float u = prevAt(src + vec2(0.0, InTexel.y));
    float d = prevAt(src - vec2(0.0, InTexel.y));
    float prev = (c * 0.6 + (l + r + u + d) * 0.1) * Decay;

    float m = handMask(uv);
    float glow = texture(GlowSampler, uv).r;
    float band = (1.0 - m) * smoothstep(0.14, 0.42, glow);
    float puff = smoothstep(0.55, 0.92, vnoise(uv * vec2(52.0, 38.0) + vec2(Time * 1.9, Time * 2.7)));
    float e = band * puff * Emit * 2.6;

    fragColor = vec4(clamp(prev + e, 0.0, 1.0), 0.0, 0.0, 1.0);
}
