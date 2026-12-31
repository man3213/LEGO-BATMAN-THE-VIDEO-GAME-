#version 450

layout(location = 0) out vec2 vUv;

layout(push_constant) uniform PushConstants {
    vec4 params0; // x=brightness, y=contrast, z=gamma, w=saturation
    vec4 params1; // x=expandTvRange, y=swapRB, z=uMax, w=vMax
    vec4 rect;    // x=scaleX, y=scaleY, z=flipY, w=reserved
} pc;

void main() {
    vec2 positions[4] = vec2[](
        vec2(-1.0, -1.0),
        vec2( 1.0, -1.0),
        vec2(-1.0,  1.0),
        vec2( 1.0,  1.0)
    );
    vec2 uvs[4] = vec2[](
        vec2(0.0, 0.0),
        vec2(1.0, 0.0),
        vec2(0.0, 1.0),
        vec2(1.0, 1.0)
    );
    vec2 p = positions[gl_VertexIndex];
    gl_Position = vec4(p.x * pc.rect.x, p.y * pc.rect.y, 0.0, 1.0);
    vec2 uv = uvs[gl_VertexIndex];
    if (pc.rect.z > 0.5) {
        uv.y = 1.0 - uv.y;
    }
    vUv = vec2(uv.x * pc.params1.z, uv.y * pc.params1.w);
}
