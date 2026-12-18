// SPDX-License-Identifier: GPL-3.0-or-later
#version 330 core

layout(location = 0) in vec3 position;
layout(location = 1) in vec3 normal;
layout(location = 2) in vec2 uv;
layout(location = 3) in ivec2 influenceRange;

uniform usamplerBuffer influences;
uniform vec4 jointRows[192];
uniform mat4 view;
uniform mat3 viewNormal;
uniform uint color;
uniform uint overlay;
uniform uint light;

out vec3 posedPosition;
out uint packedColor;
out vec2 posedUv;
out uint packedOverlay;
out uint packedLight;
out uint packedNormal;

void main() {
    vec3 p = vec3(0.0);
    vec3 n = vec3(0.0);
    for (int i = influenceRange.x; i < influenceRange.y; i++) {
        uvec2 influence = texelFetch(influences, i).xy;
        int row = int(influence.x) * 3;
        vec4 x = jointRows[row];
        vec4 y = jointRows[row + 1];
        vec4 z = jointRows[row + 2];
        float weight = uintBitsToFloat(influence.y);
        p += (vec3(dot(x.xyz, position), dot(y.xyz, position), dot(z.xyz, position))
              + vec3(x.w, y.w, z.w)) * weight;
        n += vec3(dot(x.xyz, normal), dot(y.xyz, normal), dot(z.xyz, normal)) * weight;
    }
    gl_Position = view * vec4(p, 1.0);
    posedPosition = gl_Position.xyz;
    packedColor = color;
    posedUv = uv;
    packedOverlay = overlay;
    packedLight = light;
    uvec3 snorm = uvec3(ivec3(clamp(viewNormal * n, -1.0, 1.0) * 127.0)) & 255u;
    packedNormal = snorm.x | (snorm.y << 8u) | (snorm.z << 16u);
}
