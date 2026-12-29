#version 150
in vec3 Position;
uniform vec3 ViewRight;
uniform vec3 ViewUp;
uniform vec3 ViewForward;
out vec3 ray;
out vec2 plane;
void main() {
    plane = Position.xy;
    ray = ViewForward + Position.x * ViewRight + Position.y * ViewUp;
    gl_Position = vec4(plane, 0.0, 1.0);
}
