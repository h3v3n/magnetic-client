#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;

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

// Pass 2: vertical gaussian -> smooth dilated silhouette field.
void main() {
    float radius = max(Radius, 1.0);
    float sigma = radius * 0.45;
    float sum = 0.0;
    float wsum = 0.0;
    for (int i = -12; i <= 12; i++) {
        float x = float(i) / 12.0 * radius;
        float w = exp(-(x * x) / (2.0 * sigma * sigma));
        sum += texture(InSampler, texCoord + BlurDir * InTexel * x).r * w;
        wsum += w;
    }
    fragColor = vec4(sum / wsum, 0.0, 0.0, 1.0);
}
