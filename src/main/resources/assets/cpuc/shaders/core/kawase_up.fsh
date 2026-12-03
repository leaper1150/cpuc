#version 330

uniform sampler2D InSampler;

layout(std140) uniform KawaseConfig {
    vec2 HalfPixel;
    float Offset;
    float Padding;
};

in vec2 texCoord;

out vec4 fragColor;

void main() {
    vec2 d = HalfPixel * Offset;
    vec4 sum = texture(InSampler, texCoord + vec2(-d.x * 2.0, 0.0));
    sum += texture(InSampler, texCoord + vec2(-d.x, d.y)) * 2.0;
    sum += texture(InSampler, texCoord + vec2(0.0, d.y * 2.0));
    sum += texture(InSampler, texCoord + vec2(d.x, d.y)) * 2.0;
    sum += texture(InSampler, texCoord + vec2(d.x * 2.0, 0.0));
    sum += texture(InSampler, texCoord + vec2(d.x, -d.y)) * 2.0;
    sum += texture(InSampler, texCoord + vec2(0.0, -d.y * 2.0));
    sum += texture(InSampler, texCoord + vec2(-d.x, -d.y)) * 2.0;
    fragColor = vec4(sum.rgb / 12.0, 1.0);
}
