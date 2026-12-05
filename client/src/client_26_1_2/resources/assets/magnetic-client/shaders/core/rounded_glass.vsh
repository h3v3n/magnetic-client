#version 330

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
    mat4 TextureMat;
};
layout(std140) uniform Projection {
    mat4 ProjMat;
};

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in ivec2 UV1;
in ivec2 UV2;

out vec2 texCoord0;
out vec4 vertexColor;
out vec2 localPos;
out vec2 halfSize;
out float uRadius;
out float uBorderAlpha;
out float uOpacity;

void main() {
    vec4 ndc = ProjMat * ModelViewMat * vec4(Position, 1.0);
    gl_Position = ndc;
    vec2 screenUv = (ndc.xy / ndc.w) * 0.5 + 0.5;
    float rawBorder = float(UV2.y);
    float flipV = step(500.0, rawBorder);
    texCoord0 = vec2(screenUv.x, mix(screenUv.y, 1.0 - screenUv.y, flipV));
    vertexColor = Color;
    vec2 halfSz = vec2(UV1) / 16.0;
    localPos = UV0 * halfSz;
    halfSize = halfSz;
    // UV2.x = radius16 + transparencyStep * 2048 (whole-panel fade, 16 steps)
    float rawRadius = float(UV2.x);
    float transparencyStep = floor(rawRadius / 2048.0);
    uRadius = (rawRadius - transparencyStep * 2048.0) / 16.0;
    uOpacity = 1.0 - transparencyStep / 15.0;
    uBorderAlpha = (rawBorder - flipV * 1000.0) / 255.0;
}
