#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D GlowSampler;
uniform sampler2D SmokeSampler;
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

// Pass 4: additive composite onto the main target, strictly outside the silhouette
// (hand / item textures are never touched).
void main() {
    if (handMask(texCoord) > 0.5) {
        fragColor = vec4(0.0, 0.0, 0.0, 0.0);
        return;
    }
    float glow = texture(GlowSampler, texCoord).r;
    float halo = pow(clamp(glow * 2.0, 0.0, 1.0), 1.35);
    float smoke = texture(SmokeSampler, texCoord).r;
    smoke = smoke * smoke * (3.0 - 2.0 * smoke);
    vec3 col = GlowColor.rgb * (halo * Intensity * 0.9 + smoke * 0.8)
             + vec3(halo * halo * 0.18 * Intensity);
    fragColor = vec4(col, 1.0);
}
