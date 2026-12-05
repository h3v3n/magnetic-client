#version 330

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
    mat4 TextureMat;
};

uniform sampler2D Sampler0;

in vec2 texCoord0;
in vec4 vertexColor;
in vec2 localPos;
in vec2 halfSize;
in float uRadius;
in float uBorderAlpha;
in float uOpacity;

out vec4 fragColor;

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
