#version 150
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform mat4 InverseViewProjection;
uniform vec3 Sun;
uniform vec3 SunAxis;
uniform vec4 Phase;
in vec2 plane;
out vec4 fragColor;

float square(vec2 p) {
    return max(abs(p.x), abs(p.y));
}

vec3 eclipse(vec3 scene, vec3 ray, bool sky) {
    float cover = Phase.x, dark = Phase.y, total = Phase.z;
    float luma = dot(scene, vec3(.2126,.7152,.0722));
    vec3 night = mix(scene, vec3(luma), .68) * vec3(.104,.146,.229);
    vec3 color = mix(scene, night, dark);
    float facing = dot(ray, Sun);
    if (!sky || facing < .80 || Sun.y <= 0.) return color;

    // Project on the sun's tangent plane, keeping the square fixed in the world.
    vec2 p = vec2(dot(ray, cross(SunAxis, Sun)), dot(ray, SunAxis)) / (facing * .092);
    float edge = square(p) - 1.;
    float aa = max(.001, fwidth(edge)*.6);
    float disk = 1. - smoothstep(-aa, aa, edge);
    float bite = square(p - vec2(2., -.63)*(1.-cover)) - 1.;
    float shadow = 1. - smoothstep(-aa, aa, bite);
    float appear = smoothstep(0., .13, dark);
    float r = max(0., edge);
    float theta = atan(p.y, p.x);
    float rays = .55 + .21*cos(11.*theta) + .14*sin(23.*theta) + .10*sin(57.*theta);
    vec3 silver = vec3(.68,.85,1.);
    color += silver * total * (.43*exp(-r*4.) + .21*rays*exp(-r*1.7));
    color = mix(color, mix(vec3(1.,.993,.96),vec3(.001,.002,.006),shadow), disk*appear);
    float rim = 1.-smoothstep(.012, .012+aa, abs(edge));
    color += total * (vec3(1.)*rim + silver*.58*exp(-abs(edge)*36.));
    return color;
}

void main() {
    vec2 uv = plane*.5+.5;
    vec3 color = texture(Sampler0,uv).rgb;
    float depth = texture(Sampler1,uv).r;
    vec4 pos = InverseViewProjection * vec4(plane,depth*2.-1.,1.);
    vec3 offset = pos.xyz / max(pos.w, .000001);
    if (Phase.y > 0.) color = eclipse(color, normalize(offset), depth >= .999999);
    if (Phase.w > 0.) {
        float fog = smoothstep(.25*Phase.w, Phase.w, length(offset));
        color = mix(color,vec3(1.),fog);
    }
    fragColor = vec4(color,1.);
}
