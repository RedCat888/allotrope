#version 330
#extension GL_ARB_separate_shader_objects : require

#ifdef AFFECTED_BY_FOG_AND_LIGHT
#include <minecraft:fog.glsl>
#include <minecraft:sample_lightmap.glsl>
#endif

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;
layout(location = 2) in vec2 UV0;
#ifdef AFFECTED_BY_FOG_AND_LIGHT
layout(location = 3) in ivec2 UV2;
#endif
layout(location = 4) in uvec4 BlockCenter;

#ifdef AFFECTED_BY_FOG_AND_LIGHT
uniform sampler2D Sampler2;
layout(location = 0) out float sphericalVertexDistance;
layout(location = 1) out float cylindricalVertexDistance;
#endif

layout(location = 2) out vec4 vertexColor;
layout(location = 3) out vec2 texCoord0;

void main() {
    vec3 blockCenterCamRel = vec3(BlockCenter.xyz) + vec3(0.5) + ModelOffset;
    float maxDist = float(BlockCenter.w);
    vec3 worldRelPos = Position + ModelOffset;

    if (dot(blockCenterCamRel, blockCenterCamRel) >= maxDist * maxDist) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
    } else {
        gl_Position = ProjMat * ModelViewMat * vec4(worldRelPos, 1.0);
    }

#ifdef AFFECTED_BY_FOG_AND_LIGHT
    sphericalVertexDistance = fog_spherical_distance(worldRelPos);
    cylindricalVertexDistance = fog_cylindrical_distance(worldRelPos);
    vertexColor = Color * sample_lightmap(Sampler2, UV2);
#else
    vertexColor = Color;
#endif
    texCoord0 = UV0;
}
