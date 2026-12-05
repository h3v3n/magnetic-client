#version 330
#extension GL_ARB_separate_shader_objects : require

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    mat4 TextureMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
};

uniform sampler2D Sampler0;

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;
layout(location = 2) in vec2 localPos;
layout(location = 3) flat in vec2 halfSize;
layout(location = 4) flat in float uRadius;
layout(location = 5) flat in float uBorderAlpha;
layout(location = 6) flat in float uOpacity;

layout(location = 0) out vec4 fragColor;

void main() {
    vec2 q = abs(localPos) - (halfSize - uRadius);
    float dist = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - uRadius;
    if (dist > 0.75) {
        discard;
    }

    float aa = 1.0 - smoothstep(-0.75, 0.75, dist);
    if (aa <= 0.005) {
        discard;
    }
    vec3 blurred = texture(Sampler0, texCoord0).rgb;
    vec3 glassRgb = mix(blurred, vertexColor.rgb, vertexColor.a);

    // Smooth 1px inner border: rgba(255, 255, 255, uBorderAlpha)
    float borderMask = smoothstep(-1.6, -0.6, dist) * (1.0 - smoothstep(-0.2, 0.6, dist));
    vec3 finalRgb = mix(glassRgb, vec3(1.0), borderMask * uBorderAlpha);

    fragColor = vec4(finalRgb, aa * uOpacity) * ColorModulator;
}
