#version 330
#extension GL_ARB_separate_shader_objects : require

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    mat4 TextureMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
};
layout(std140) uniform Projection {
    mat4 ProjMat;
};

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;
layout(location = 3) in vec2 UV3;
layout(location = 4) in ivec2 UV1;
layout(location = 5) in ivec2 UV2;

layout(location = 0) out vec2 texCoord0;
layout(location = 1) out vec4 vertexColor;
layout(location = 2) out vec2 localPos;
layout(location = 3) flat out vec2 halfSize;
layout(location = 4) flat out float uRadius;
layout(location = 5) flat out float uBorderAlpha;
layout(location = 6) flat out float uOpacity;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    texCoord0 = UV0;
    vertexColor = Color;
    localPos = UV3;
    halfSize = vec2(UV1) / 16.0;
    // UV2.x = radius16 + transparencyStep * 2048 (whole-panel fade, 16 steps)
    float rawRadius = float(UV2.x);
    float transparencyStep = floor(rawRadius / 2048.0);
    uRadius = (rawRadius - transparencyStep * 2048.0) / 16.0;
    uOpacity = 1.0 - transparencyStep / 15.0;
    uBorderAlpha = float(UV2.y) / 255.0;
}
