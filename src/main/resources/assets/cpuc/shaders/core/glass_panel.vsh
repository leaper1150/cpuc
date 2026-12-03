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
flat out vec4 vBaseColor;
flat out vec3 vAccentColor;
flat out vec3 vParamsA; // (shadowOpacity, borderOpacity, elevation)
flat out vec3 vParamsB; // (blurStrength, grainIntensity, accentGlow)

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

    vBaseColor = Color;
    vAccentColor = clamp(Normal * 0.5 + 0.5, 0.0, 1.0);

    int packedA = int(Position.z + 0.5);
    vParamsA = vec3(
        float((packedA >> 16) & 255) / 255.0,
        float((packedA >> 8) & 255) / 255.0,
        float(packedA & 255) / 255.0
    );

    int packedB = int(LineWidth + 0.5);
    vParamsB = vec3(
        float((packedB >> 16) & 255) / 255.0,
        (float((packedB >> 8) & 255) / 255.0) * 0.10,
        float(packedB & 255) / 255.0
    );
}
