#version 150
uniform sampler2D Sampler0;
uniform vec3 Eye;
uniform vec3 Clock;
in vec3 ray;
in vec2 plane;
out vec4 fragColor;

const float PI = 3.14159265;
const float pitch = 3.65;
const vec3 amber = vec3(1.0,.385,.087);
const vec3 mint = vec3(.073,.92,.76);
const vec3 violet = vec3(.56,.27,1.);
float t, moving, power, surge;

float hash(vec3 p) {
    p = fract(p * vec3(.1031,.1030,.0973));
    p += dot(p,p.yzx + 33.33);
    return fract((p.x+p.y)*p.z);
}
float hi(vec3 v) {return max(v.x,max(v.y,v.z));}
float lo(vec3 v) {return min(v.x,min(v.y,v.z));}
float box(vec2 v) {return max(abs(v.x),abs(v.y));}
float bell(float x) {return exp2(-x*x);}
vec2 face(vec3 p, vec3 n) {
    if (n.x > .5) return p.zy;
    if (n.y > .5) return p.xz;
    return p.xy;
}
vec3 tint(float h) { return h < .50 ? amber : (h < .76 ? mint : violet); }

// The leading edge and its slower decay travel through each row in sequence.
float front(vec3 p) {
    float side = 1.-2.*mod(floor(moving/8.),2.);
    float d = dot(p,vec3(.78*side,-.245,-.575)) - (mod(moving,8.)-4.)*23.;
    return bell(d*.19) + .23*bell((d+6.)*.09);
}
float blink(vec3 cell, float h) {
    float k = moving*(.76+h*.5) + 7.*h;
    return .13+.87*step(.72,hash(cell+floor(k)))+.11*sin(k*5.);
}
vec3 motif(vec2 uv, float h) {
    vec2 v = clamp(uv, .001, .999);
    float frame = mod(floor(moving*3.+4.*h),4.);
    return textureLod(Sampler0, vec2(v.x, (1.-v.y+frame)*.25), 0.).rgb;
}

// Solid single-block modules. The original pixel grid remains readable at close range.
vec3 module(vec2 uv, vec3 normal, vec3 cell, vec3 loc, float h, float depth) {
    vec3 tone = tint(h);
    vec2 q = abs(uv-.5);
    vec2 texel = floor(q*16.);
    float r = max(q.x,q.y);
    float grid = max(texel.x,texel.y);
    float light = blink(cell,h);
    float wave = front(loc);
    float lit = power*(.09 + 1.1*light + wave*2.45 + surge*1.35);
    vec3 tex = motif(uv,h);
    float albedo = dot(tex,vec3(.32,.52,.16));
    float shade = dot(normal,vec3(.34,.92,.67));
    vec3 base = mix(vec3(.03,.037,.088),tone,.64)*(.035+.74*albedo*albedo*albedo)*shade;
    base *= mix(.16,1.,power);
    base *= .6 + .4*smoothstep(0.,.06,.5-r);
    base += vec3(.036,.042,.092)*albedo*albedo;
    // Square recess and six by six lamp matrix.
    if (grid <= 3.) {
        base *= .13;
        if (grid == 3.) base += tone * (.04+.18*lit) * step(.33,albedo);
        else {
            vec2 led = fract(uv*16.)-.5;
            float lamp = step(.54,hash(vec3(floor(uv*16.), 57.*h+floor(moving*2.))));
            float dotLight = 1.-smoothstep(.18,.46,box(led));
            base += (tone+.22)*lit*dotLight*(.15+lamp*1.18);
        }
    }
    float rim = 1.-smoothstep(.0,.015+depth*.00014,abs(r-.477));
    float corner = step(.355,min(q.x,q.y));
    float dash = step(.47,albedo) * step(.36,r) * step(.78,abs(sin((uv.x+uv.y)*51.)));
    base += tone*lit*(.18*rim + .62*rim*corner + .27*dash);
    base += tone*lit*bell(length(q)*5.)*.49;
    base += (tone+.12)*lit*max(0.,1.-5.*r)*smoothstep(8.,29.,depth);
    return base;
}

// Intersect only the cells crossed by a ray. No world blocks or offscreen chunks are required.
vec3 lattice(vec3 ro, vec3 rd) {
    vec3 inv = 1./rd;
    vec3 stride = sign(rd);
    vec3 cell = floor(ro/pitch);
    vec3 edge = ((cell+step(vec3(0.),rd))*pitch-ro)*inv;
    vec3 delta = pitch*abs(inv);
    float dist = 0.;
    vec3 result = vec3(.008,.011,.033);
    vec3 air = vec3(0.);
    for (int i=0;i<60;i++) {
        vec3 c = (cell+.5)*pitch;
        vec3 rel = c-ro;
        float seed = hash(cell);
        float size = .60 + .28*seed;
        float end = lo(edge);
        if (hi(abs(c)) < 5. || (hi(abs(c)) < 6. && seed < .55)) {
            vec3 crossAxis = step(edge,vec3(end));
            cell += crossAxis*stride;
            edge += delta*crossAxis;
            dist = end;
            continue;
        }
        vec3 mid = rel*inv;
        vec3 width = abs(inv)*size;
        vec3 entry = mid-width;
        float near = hi(entry);
        float far = lo(mid+width);
        bool solid = near > .0 && near <= far;
        float limit = solid ? near : end;
        float trans = exp2(-dist*.074);
        vec3 glow = tint(seed);
        // Light bleeds around the nearest edges even when the ray misses the cube.
        vec3 a = ro+clamp(dot(rel,rd),dist,limit)*rd-c;
        float gap = length(max(abs(a)-size,0.));
        float energy = power*(.035+blink(cell,seed)+2.25*front(c)+surge);
        air += trans*glow*energy*.054*exp2(-gap*3.6);
        // Faint orthogonal signal filaments through three axes of each bank.
        vec3 tangent = cross(rel,rd);
        vec3 sep = abs(tangent)*inversesqrt(max(vec3(.0001),1.-rd*rd));
        vec3 when = (dot(rel,rd)-rel*rd)/max(vec3(.0001),1.-rd*rd);
        vec3 good = step(vec3(dist),when)*step(when,vec3(limit));
        float thin = .006+.0007*dist;
        vec3 bright = exp2(-sep/(thin*3.))*.16+exp2(-sep/thin)*.45;
        air += trans*glow*energy*dot(good,bright);
        if (solid) {
            vec3 n = step(vec3(near),entry);
            vec3 p = ro+near*rd;
            vec2 uv = .5+.5*face((p-c)/size,n);
            vec3 color = module(uv,n,cell,p,seed,near);
            float haze = exp2(-.041*near);
            result = mix(vec3(.008,.013,.041)*(.35+.65*power), color, haze);
            result += power*(1.-haze)*haze*vec3(.018,.044,.12);
            break;
        }
        vec3 axis = step(edge,vec3(end));
        cell += axis*stride;
        edge += delta*axis;
        dist = end;
    }
    return result + air;
}

// The collision boundary is just an arm away. The inner faces are cut through like a grille.
vec3 shell(vec3 ro,vec3 rd,vec3 beyond) {
    vec3 hits = (sign(rd)*1.5-ro)/rd;
    float d = lo(hits);
    vec3 n = step(hits,vec3(d));
    vec3 p = ro+rd*d;
    vec2 xy = face(p,n);
    vec2 uv = fract(xy+.5);
    vec2 q = abs(uv-.5);
    float rim = .5-max(q.x,q.y);
    float corner = .5-min(q.x,q.y);
    float outer = 1.5-box(xy);
    vec3 cell = floor(p*.999+.5)+n*sign(p);
    float h = hash(cell);
    float sector = dot(cell.xz,cell.xz) < .5 ? 7. : floor(mod(atan(cell.x,cell.z)/(2.*PI)*8.+.5,8.));
    float aware = smoothstep(.0,.32,t-Clock.z-sector*.5);
    vec3 tone = mix(tint(h),vec3(1.,.55,.125),aware);
    float light = power*(.10+.34*blink(cell,h)+front(p)*.75+surge*.64)+aware*1.6;
    float band = smoothstep(.065,.115,max(.12-outer,.16-corner));
    float metal = max(1.-smoothstep(.048,.052,outer),1.-smoothstep(.065,.069,corner));
    float bevel = bell((outer-.037)*175.)+.55*bell((corner-.058)*220.);
    vec3 tex = motif(uv,h);
    vec3 frame = vec3(.023,.022,.044) + tex*.14 + tone*light*(bevel+.07);
    if (corner < .069) frame = vec3(.023,.029,.046) + amber*(power*.35+aware)*bell(corner*36.);
    vec3 col = mix(beyond,frame,metal);
    float wire = bell(rim*370.);
    float contact = step(.41,corner)+step(.083,corner)*step(corner,.156);
    col += tone*light*(wire*(.13+.57*contact)+.085*exp2(-rim*44.)+.048*band);
    col += tone*light*(.21*bell(outer*9.)+.33*bell(corner*11.));
    // Only the closest layer responds to the visitor after the total shutdown.
    if (aware > 0.) {
        float r = max(q.x,q.y);
        col += tone*aware*(.19*bell((r-.355)*46.)+.66*bell((r-.355)*280.));
        col += tone*aware*(.35*bell(r*6.)+.92*step(r,.06));
        vec2 pixel = floor(q*16.);
        float glyph = step(4.,max(pixel.x,pixel.y)) * step(5.,pixel.x+pixel.y);
        col += tone*aware*(.09*tex+.31*glyph*tex*tex);
    }
    return col;
}

void main() {
    t = Clock.x;
    moving = min(t,Clock.y);
    power = 1.-smoothstep(Clock.y-.07,Clock.y,t);
    surge = .86*bell((moving-22.6)*2.) + 1.2*bell((moving-46.6)*1.7);
    vec3 rd = normalize(ray);
    rd = mix(rd,vec3(.00001),lessThan(abs(rd),vec3(.00001)));
    vec3 ro = clamp(Eye,vec3(-1.485),vec3(1.485));
    vec3 col = shell(ro,rd,lattice(ro,rd));
    col += vec3(.008,.014,.039)*power*(.30+surge);
    col *= 1.-.26*dot(plane,plane);
    col *= smoothstep(.0,.68,t);
    col += vec3(1.,.63,.24)*.28*smoothstep(58.7,59.6,t);
    fragColor = vec4(1.-exp(-col*1.6),1.);
}
