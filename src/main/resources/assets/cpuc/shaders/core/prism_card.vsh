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
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;
in float LineWidth;

out vec2 vLocalPos;
flat out vec2 vSize;
flat out vec4 vRadii;
flat out vec4 vPrimary;     // accentPrimary RGB + intensity A
flat out vec3 vSecondary;   // accentSecondary RGB
flat out vec2 vSeedTime;    // (seed, timeSec)
flat out vec4 vInteract;    // (hover, active, mouseRelX, mouseRelY)

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position.xy, 0.0, 1.0);

    vLocalPos = UV0;
    vSize = max(vec2(UV1) * 0.125, vec2(1.0));

    int u2 = UV2.x & 65535;
    int v2 = UV2.y & 65535;
    vRadii = vec4(
        float(u2 & 255),
        float((u2 >> 8) & 255),
        float(v2 & 255),
        float((v2 >> 8) & 255)
    ) * 0.5;

    vPrimary = Color;
    vSecondary = clamp(Normal * 0.5 + 0.5, 0.0, 1.0);

    // Position.z encodes seedIdx * 256.0 + timeWrapped
    float seedIdx = floor(Position.z / 256.0);
    float timeSec = mod(Position.z, 256.0);
    vSeedTime = vec2(seedIdx, timeSec);

    int packedInteract = int(LineWidth + 0.5);
    float hoverAmt = float((packedInteract >> 18) & 63) / 63.0;
    float activeAmt = float((packedInteract >> 12) & 63) / 63.0;
    float mx = (float((packedInteract >> 6) & 63) / 63.0) * 1.5 - 0.25;
    float my = (float(packedInteract & 63) / 63.0) * 1.5 - 0.25;
    vInteract = vec4(hoverAmt, activeAmt, mx, my);
}
