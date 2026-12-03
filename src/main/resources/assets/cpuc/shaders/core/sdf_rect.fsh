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
flat in vec4 vPrimaryColor;
flat in vec3 vSecondaryRgb;
flat in vec3 vAux;
flat in int vMode;

out vec4 fragColor;

float sdRoundedBox4(vec2 p, vec2 b, vec4 radii) {
    vec2 rPair = (p.x > 0.0) ? vec2(radii.y, radii.z) : vec2(radii.x, radii.w);
    float r = (p.y > 0.0) ? rPair.y : rPair.x;
    r = clamp(r, 0.0, min(b.x, b.y));
    vec2 q = abs(p) - b + r;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

float sdChamferDiamond(vec2 p, float r, float chamfer) {
    vec2 q = abs(p);
    // L1 diamond rotated 45 deg, softly chamfered at vertices
    float dL1 = (q.x + q.y - r) * 0.70710678;
    float dBox = max(q.x, q.y) - r * (1.0 - chamfer * 0.25);
    return max(dL1, dBox);
}

void main() {
    vec2 halfSize = vSize * 0.5;
    vec2 p = vLocalPos - halfSize;

    vec4 outColor = vec4(0.0);

    if (vMode == 0) {
        // MODE 0: Anti-aliased per-corner rounded rect + crisp inner border
        float d = sdRoundedBox4(p, halfSize, vRadii);
        float outerMask = 1.0 - smoothstep(-0.60, 0.60, d);
        if (outerMask <= 0.001) {
            discard;
        }

        float borderAlpha = vAux.x;
        float borderWidth = vAux.y * 63.75; // 0.25px steps up to 63.75px

        vec4 fill = vPrimaryColor;
        if (borderWidth > 0.05 && borderAlpha > 0.002) {
            float innerMask = 1.0 - smoothstep(-borderWidth - 0.60, -borderWidth + 0.60, d);
            float borderMix = clamp(1.0 - innerMask, 0.0, 1.0);
            vec4 border = vec4(vSecondaryRgb, borderAlpha);

            // Blend border over fill cleanly
            float aFill = fill.a * innerMask;
            float aBorder = border.a * borderMix;
            float aTotal = aBorder + aFill * (1.0 - aBorder);
            if (aTotal <= 0.001) {
                discard;
            }
            vec3 rgb = (border.rgb * aBorder + fill.rgb * aFill * (1.0 - aBorder)) / aTotal;
            outColor = vec4(rgb, aTotal * outerMask);
        } else {
            outColor = vec4(fill.rgb, fill.a * outerMask);
        }
    } else if (vMode == 1) {
        // MODE 1: Anti-aliased per-corner rounded gradient rect
        float d = sdRoundedBox4(p, halfSize, vRadii);
        float mask = 1.0 - smoothstep(-0.60, 0.60, d);
        if (mask <= 0.001) {
            discard;
        }
        float rightAlpha = vAux.x;
        float vertical = step(0.5, vAux.y);
        float t = mix(
            clamp(vLocalPos.x / max(vSize.x, 1.0), 0.0, 1.0),
            clamp(vLocalPos.y / max(vSize.y, 1.0), 0.0, 1.0),
            vertical
        );
        vec4 c0 = vPrimaryColor;
        vec4 c1 = vec4(vSecondaryRgb, rightAlpha);
        vec4 grad = mix(c0, c1, t);
        outColor = vec4(grad.rgb, grad.a * mask);
    } else if (vMode == 2) {
        // MODE 2: Chamfered Prismatic Micro-Diamond Accent
        float r = min(halfSize.x, halfSize.y);
        float chamfer = vAux.x;
        float d = sdChamferDiamond(p, r, chamfer);
        float mask = 1.0 - smoothstep(-0.60, 0.60, d);
        if (mask <= 0.001) {
            discard;
        }
        // Subtle faceted top-left crystal highlight
        float facet = clamp((-p.x - p.y) / max(r * 1.6, 1.0), 0.0, 1.0);
        vec3 rgb = mix(vPrimaryColor.rgb, min(vPrimaryColor.rgb + vec3(0.32), vec3(1.0)), facet * 0.55);
        outColor = vec4(rgb, vPrimaryColor.a * mask);
    } else {
        // MODE 3: Cursor-Tracked Prismatic Border Spotlight
        float d = sdRoundedBox4(p, halfSize, vRadii);
        float borderBand = (1.0 - smoothstep(-0.55, 0.55, d)) * smoothstep(-1.75, -0.45, d);
        if (borderBand <= 0.001) {
            discard;
        }
        // Unpack mouseRel from [-0.5, 1.5]
        vec2 mouseRel = vAux.xy * 2.0 - 0.5;
        float intensity = vAux.z;
        vec2 mousePx = mouseRel * vSize;
        float distPx = length(vLocalPos - mousePx);
        float radiusPx = max(min(vSize.x, vSize.y) * 0.85, 48.0);
        float spot = exp(-(distPx * distPx) / (radiusPx * radiusPx * 0.55));
        float alpha = borderBand * spot * intensity * vPrimaryColor.a;
        if (alpha <= 0.002) {
            discard;
        }
        vec3 rgb = mix(vPrimaryColor.rgb, vec3(0.96, 0.99, 1.0), spot * 0.45);
        outColor = vec4(rgb, alpha);
    }

    if (outColor.a <= 0.001) {
        discard;
    }
    fragColor = outColor * ColorModulator;
}
