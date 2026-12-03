#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;

layout(std140) uniform SamplerInfo {
    vec2 OutSize;
    vec2 InSize;
};

layout(std140) uniform KawaseConfig {
    float Offset;
};

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

void main() {
    vec2 halfpixel = (1.0 / InSize) * 0.5;
    vec2 off = halfpixel * Offset;

    vec4 sum = texture(InSampler, texCoord + vec2(-off.x * 2.0, 0.0));
    sum += texture(InSampler, texCoord + vec2(-off.x, off.y)) * 2.0;
    sum += texture(InSampler, texCoord + vec2(0.0, off.y * 2.0));
    sum += texture(InSampler, texCoord + vec2(off.x, off.y)) * 2.0;
    sum += texture(InSampler, texCoord + vec2(off.x * 2.0, 0.0));
    sum += texture(InSampler, texCoord + vec2(off.x, -off.y)) * 2.0;
    sum += texture(InSampler, texCoord + vec2(0.0, -off.y * 2.0));
    sum += texture(InSampler, texCoord + vec2(-off.x, -off.y)) * 2.0;

    fragColor = vec4(sum.rgb / 12.0, 1.0);
}
