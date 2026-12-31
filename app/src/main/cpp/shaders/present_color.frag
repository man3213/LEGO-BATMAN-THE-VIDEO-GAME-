#version 450

layout(location = 0) in vec2 vUv;
layout(location = 0) out vec4 outColor;

layout(set = 0, binding = 0) uniform sampler2D uTex;

layout(push_constant) uniform PushConstants {
    vec4 params0; // x=brightness, y=contrast, z=gamma, w=saturation
    vec4 params1; // x=expandTvRange, y=swapRB, z=uMax, w=vMax
    vec4 rect;    // x=scaleX, y=scaleY, z=flipY, w=reserved
} pc;

void main() {
    vec3 c = texture(uTex, vUv).rgb;
    if (pc.params1.y > 0.5) {
        c = c.bgr;
    }
    if (pc.params1.x > 0.5) {
        c = clamp((c - vec3(16.0 / 255.0)) * (255.0 / 219.0), 0.0, 1.0);
    }
    c = clamp((c - 0.5) * pc.params0.y + 0.5 + pc.params0.x, 0.0, 1.0);
    float invGamma = 1.0 / max(pc.params0.z, 0.25);
    c = pow(max(c, vec3(0.0)), vec3(invGamma));
    float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
    c = clamp(mix(vec3(luma), c, pc.params0.w), 0.0, 1.0);
    outColor = vec4(c, 1.0);
}
