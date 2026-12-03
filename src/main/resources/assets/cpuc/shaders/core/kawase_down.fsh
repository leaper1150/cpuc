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
    vec4 sum = texture(InSampler, texCoord) * 4.0;
    sum += texture(InSampler, texCoord - d);
    sum += texture(InSampler, texCoord + d);
    sum += texture(InSampler, texCoord + vec2(d.x, -d.y));
    sum += texture(InSampler, texCoord - vec2(d.x, -d.y));
    fragColor = vec4(sum.rgb * 0.125, 1.0);
}
