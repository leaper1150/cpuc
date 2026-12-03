#version 330

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
    mat4 TextureMat;
};

in vec2 vLocalPos;
flat in vec2 vSize;
flat in vec4 vRadii;
flat in vec4 vPrimary;     // accentPrimary RGB + intensity A
flat in vec3 vSecondary;   // accentSecondary RGB
flat in vec2 vSeedTime;    // (seed, timeSec)
flat in vec4 vInteract;    // (hover, active, mouseRelX, mouseRelY)

out vec4 fragColor;

float sdRoundedBox4(vec2 p, vec2 b, vec4 radii) {
    vec2 rPair = (p.x > 0.0) ? vec2(radii.y, radii.z) : vec2(radii.x, radii.w);
    float r = (p.y > 0.0) ? rPair.y : rPair.x;
    r = clamp(r, 0.0, min(b.x, b.y));
    vec2 q = abs(p) - b + r;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

// Ultra-fast loop-free analytical aurora & crystalline sheen (~10x faster than 9-octave FBM)
void main() {
    vec2 halfSize = vSize * 0.5;
    vec2 p = vLocalPos - halfSize;
    float d = sdRoundedBox4(p, halfSize, vRadii);
    float mask = 1.0 - smoothstep(-0.65, 0.65, d);
    if (mask <= 0.001) {
        discard;
    }

    vec2 uv = vLocalPos / max(vSize, vec2(1.0));
    float aspect = vSize.x / max(vSize.y, 1.0);
    vec2 pAspect = (uv - 0.5) * vec2(aspect, 1.0);

    float seed = vSeedTime.x;
    float hoverAmt = vInteract.x;
    float activeAmt = vInteract.y;
    vec2 mouseRel = vInteract.zw;
    float intensity = vPrimary.a;
    float t = vSeedTime.y * (0.28 + 0.14 * activeAmt);

    float phaseA = seed * 1.913;
    float phaseB = seed * 3.179;
    float w1 = sin(pAspect.x * 2.6 + pAspect.y * 1.4 + t + phaseA);
    float w2 = cos(pAspect.y * 2.9 - pAspect.x * 1.7 - t * 0.8 + phaseB);
    float aurora = 0.5 + 0.28 * w1 + 0.22 * w2;
    float ridge = sin((pAspect.x * 1.8 - pAspect.y * 2.1 + w1 * 0.55) * 2.4 + t * 0.5);
    float caustic = pow(clamp(1.0 - abs(ridge), 0.0, 1.0), 4.0);

    // Cursor-reactive optical specular halo
    vec2 cursorDelta = (uv - mouseRel) * vec2(aspect, 1.0);
    float cursorGlow = exp(-dot(cursorDelta, cursorDelta) * 5.0) * (0.25 + 0.75 * hoverAmt);

    vec3 obsidian = vec3(0.035, 0.045, 0.072);
    vec3 accentMix = mix(vPrimary.rgb, vSecondary, clamp(aurora, 0.0, 1.0));

    float energy = (0.26 + 0.44 * activeAmt + 0.24 * hoverAmt) * max(intensity, 0.14);
    vec3 rgb = obsidian;
    rgb += accentMix * (aurora * 0.46 * energy);
    rgb += mix(vPrimary.rgb, vec3(0.92, 0.97, 1.0), 0.45) * (caustic * 0.24 * energy);
    rgb += mix(vPrimary.rgb, vSecondary, 0.35) * (cursorGlow * 0.38 * max(intensity, 0.22));

    // Crisp 1px top-left prism rim inside card
    float rim = smoothstep(-1.35, -0.25, d) * mask;
    float rimBoost = 0.22 + 0.48 * activeAmt + 0.30 * hoverAmt;
    vec3 rimColor = mix(vPrimary.rgb, vec3(0.90, 0.96, 1.0), 0.35);
    rgb = mix(rgb, rimColor, clamp(rim * rimBoost, 0.0, 0.85));

    float alpha = clamp((0.82 + 0.14 * activeAmt + 0.04 * hoverAmt) * mask, 0.0, 1.0);
    fragColor = vec4(clamp(rgb, 0.0, 1.0), alpha) * ColorModulator;
}
