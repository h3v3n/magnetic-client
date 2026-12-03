#version 330
#extension GL_ARB_separate_shader_objects : require

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
    mat4 TextureMat;
};
layout(std140) uniform Projection {
    mat4 ProjMat;
};

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;
layout(location = 3) in ivec2 UV1;
layout(location = 4) in ivec2 UV2;

layout(location = 0) out vec2 texCoord0;
layout(location = 1) out vec4 vertexColor;
layout(location = 2) out vec2 localPos;
layout(location = 3) flat out vec2 halfSize;
layout(location = 4) flat out float uRadius;
layout(location = 5) flat out float uBorderAlpha;

void main() {
    vec4 ndc = ProjMat * ModelViewMat * vec4(Position, 1.0);
    gl_Position = ndc;
    texCoord0 = (ndc.xy / ndc.w) * 0.5 + 0.5;
    vertexColor = Color;
    vec2 halfSz = vec2(UV1) / 16.0;
    localPos = UV0 * halfSz;
    halfSize = halfSz;
    uRadius = float(UV2.x) / 16.0;
    uBorderAlpha = float(UV2.y) / 255.0;
}
