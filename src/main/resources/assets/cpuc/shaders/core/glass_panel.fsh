#version 330

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
    mat4 TextureMat;
};
layout(std140) uniform Globals {
    ivec3 CameraBlockPos;
    vec3 CameraOffset;
    vec2 ScreenSize;
    float GlintAlpha;
    float GameTime;
    int MenuBlurRadius;
    int UseRgss;
};

uniform sampler2D Sampler0;

in vec2 vLocalPos;
flat in vec2 vSize;
flat in vec4 vRadii;
flat in vec4 vBaseColor;
flat in vec3 vAccentColor;
flat in vec3 vParamsA; // (shadowOpacity, borderOpacity, elevation)
flat in vec3 vParamsB; // (blurStrength, grainIntensity, accentGlow)

out vec4 fragColor;

// Per-corner rounded box SDF: radii = vec4(rTL, rTR, rBR, rBL)
float sdRoundedBox4(vec2 p, vec2 b, vec4 radii) {
    vec2 rPair = (p.x > 0.0) ? vec2(radii.y, radii.z) : vec2(radii.x, radii.w);
    float r = (p.y > 0.0) ? rPair.y : rPair.x;
    r = clamp(r, 0.0, min(b.x, b.y));
    vec2 q = abs(p) - b + r;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

// High-frequency Interleaved Gradient Noise for crisp micro-frost grain
float ignNoise(vec2 pixelCoord) {
    vec3 magic = vec3(0.06711056, 0.00583715, 52.9829189);
    return fract(magic.z * fract(dot(pixelCoord, magic.xy)));
}

void main() {
    vec2 halfSize = vSize * 0.5;
    vec2 p = vLocalPos - halfSize;

    float d = sdRoundedBox4(p, halfSize, vRadii);

    float shadowOpacity = vParamsA.x;
    float borderOpacity = vParamsA.y;
    float elevation = vParamsA.z;

    float blurStrength = vParamsB.x;
    float grainIntensity = vParamsB.y;
    float accentGlow = vParamsB.z;

    // Anti-aliased panel fill mask
    float aa = 1.0 - smoothstep(-0.65, 0.65, d);

    // Analytical dual-layer outer drop shadow (ambient + offset directional key shadow)
    float shadowAlpha = 0.0;
    if (shadowOpacity > 0.002 && d > -1.0) {
        float shadowSpread = mix(5.0, 18.0, elevation);
        vec2 shadowOffset = vec2(0.0, mix(1.5, 5.5, elevation));
        float dShadow = sdRoundedBox4(p - shadowOffset, halfSize - vec2(0.25), vRadii);
        float keyShadow = exp(-max(dShadow, 0.0) / max(shadowSpread * 0.42, 1.0));
        float ambientShadow = exp(-max(d, 0.0) / max(shadowSpread * 0.25, 1.0));
        float outerMask = 1.0 - aa;
        shadowAlpha = (keyShadow * 0.72 + ambientShadow * 0.28) * shadowOpacity * outerMask;
        // Clean feather to zero before quad boundary
        float edgeFade = 1.0 - smoothstep(shadowSpread * 0.78, shadowSpread + 2.0, max(d, dShadow));
        shadowAlpha *= edgeFade;
    }

    if (aa <= 0.001 && shadowAlpha <= 0.002) {
        discard;
    }

    vec3 panelRgb = vBaseColor.rgb;
    float panelAlpha = vBaseColor.a;

    // Optical backdrop blur sampling with subtle chromatic vibrancy preservation
    if (aa > 0.001) {
        vec2 safeScreen = max(ScreenSize, vec2(1.0));
        vec2 screenUv = clamp(gl_FragCoord.xy / safeScreen, vec2(0.001), vec2(0.999));

        if (blurStrength > 0.004) {
            // Fast single-tap optical backdrop lookup (3x fewer texture fetches than RGB dispersion)
            vec3 backdrop = texture(Sampler0, screenUv).rgb;

            // Slight luminance-preserving saturation lift so frosted obsidian stays luminous
            float luma = dot(backdrop, vec3(0.2126, 0.7152, 0.0722));
            backdrop = mix(vec3(luma), backdrop, 1.12);

            float tintMix = clamp(vBaseColor.a, 0.15, 0.94);
            panelRgb = mix(backdrop, vBaseColor.rgb, tintMix);
            // Smoothly blend frosted opacity when blur is active
            panelAlpha = mix(vBaseColor.a, 0.985, clamp(blurStrength * 0.92, 0.0, 1.0));
        }

        // Subtle vertical depth sheen (cool top lift -> grounded obsidian base)
        float vertNorm = clamp(vLocalPos.y / max(vSize.y, 1.0), 0.0, 1.0);
        panelRgb += vec3(0.028, 0.032, 0.044) * (1.0 - vertNorm) * (0.45 + 0.55 * borderOpacity);
        panelRgb -= vec3(0.015, 0.015, 0.020) * vertNorm;

        // Subtle accent atmospheric bloom inside active panels
        if (accentGlow > 0.004) {
            float topBloom = exp(-vertNorm * 3.2) * accentGlow * 0.16;
            float edgeBloom = smoothstep(-10.0, 0.0, d) * accentGlow * 0.14;
            panelRgb += vAccentColor * (topBloom + edgeBloom);
        }

        // Procedural ~1.5% micro-noise frost grain
        if (grainIntensity > 0.0005) {
            float grain = (ignNoise(gl_FragCoord.xy) - 0.5) * 2.0 * grainIntensity;
            panelRgb += vec3(grain);
        }

        // Directional top-left specular bevel rim + 0.5px prismatic edge sheen
        if (borderOpacity > 0.002 || accentGlow > 0.004) {
            vec2 grad = vec2(dFdx(d), dFdy(d));
            float gradLen = length(grad);
            vec2 normal2d = (gradLen > 1e-4) ? (grad / gradLen) : normalize(p + vec2(1e-4));

            // Top-left key light direction in screen-space (+y down)
            vec2 lightDir = normalize(vec2(-0.62, -0.78));
            float topLeftDot = clamp(dot(normal2d, lightDir), 0.0, 1.0);
            float bottomRightDot = clamp(dot(normal2d, -lightDir), 0.0, 1.0);

            // Outer 1.15px crisp bevel border
            float borderBand = smoothstep(-1.45, -0.35, d) * aa;
            // Fine 0.5px inner specular hairline
            float innerHairline = smoothstep(-2.0, -1.1, d) * (1.0 - smoothstep(-1.1, -0.4, d));

            // Subtle prismatic sheen traveling along the perimeter
            float angle = atan(p.y, p.x);
            float prismWave = 0.5 + 0.5 * sin(angle * 2.0 + GameTime * 38.0);
            vec3 prismHue = mix(vAccentColor, vec3(0.75, 0.90, 1.0), 0.35 + 0.30 * prismWave);

            vec3 bevelColor = mix(vec3(0.55, 0.62, 0.74), vec3(0.95, 0.98, 1.0), topLeftDot);
            bevelColor = mix(bevelColor, prismHue, 0.22 + 0.58 * accentGlow);

            float bevelStrength = borderOpacity * (0.28 + 0.72 * pow(topLeftDot, 1.35)) + accentGlow * 0.42;
            panelRgb = mix(panelRgb, bevelColor, clamp(borderBand * bevelStrength, 0.0, 0.92));

            // Recessed subtle shadow on bottom-right inner bevel
            panelRgb *= 1.0 - borderBand * bottomRightDot * borderOpacity * 0.18;

            // Crisp micro-specular glint along top-left edge
            panelRgb += vec3(0.95, 0.98, 1.0) * innerHairline * pow(topLeftDot, 2.2) * borderOpacity * 0.22;
        }
    }

    // Composite panel over outer shadow in straight-alpha space
    float outAlpha = aa * panelAlpha + shadowAlpha * (1.0 - aa * panelAlpha);
    if (outAlpha <= 0.001) {
        discard;
    }

    vec3 shadowRgb = vec3(0.01, 0.015, 0.03);
    vec3 outRgb = (panelRgb * (aa * panelAlpha) + shadowRgb * (shadowAlpha * (1.0 - aa * panelAlpha))) / outAlpha;

    fragColor = vec4(clamp(outRgb, 0.0, 1.0), clamp(outAlpha, 0.0, 1.0)) * ColorModulator;
}
