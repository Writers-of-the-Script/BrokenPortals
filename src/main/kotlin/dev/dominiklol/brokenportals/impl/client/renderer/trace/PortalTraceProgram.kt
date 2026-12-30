package dev.dominiklol.brokenportals.impl.client.renderer.trace

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.logging.LogUtils
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import org.lwjgl.opengl.*
import org.lwjgl.system.MemoryUtil

internal object PortalTraceProgram {
    const val MAX_REGIONS = 8
    const val PORTAL_TEXELS = 6

    private val logger = LogUtils.getLogger()

    private const val VERTEX = """
    #version 150

    in vec3 aPos;
    out vec2 screenPos;

    void main() {
        screenPos = aPos.xy;
        gl_Position = vec4(aPos, 1.0);
    }
"""

    private const val FRAGMENT = """
    #version 150

    in vec2 screenPos;

    uniform usamplerBuffer Cells;
    uniform samplerBuffer Quads;
    uniform samplerBuffer Portals;
    uniform sampler2D Atlas;
    uniform sampler2D Lightmap;
    uniform samplerBuffer Objects;
    uniform samplerBuffer ObjectQuads;
    uniform sampler2D ObjectAtlas;
    uniform ivec4 RegionObjects[$MAX_REGIONS];
    uniform bool HideSelf;
    uniform bool HideNearSelf;

    uniform mat3 RayDir;
    uniform vec3 RayOrigin;
    uniform vec4 StartPlane;
    uniform vec3 StartCorner;
    uniform vec3 StartRight;
    uniform vec3 StartUp;
    uniform int StartRegion;
    uniform int StartPortal;
    uniform int MaxHops;
    uniform int MaxSteps;
    uniform float HopFadeStart;
    uniform ivec4 RegionCells[$MAX_REGIONS];
    uniform ivec2 RegionPortals[$MAX_REGIONS];

    uniform vec4 FogColor;
    uniform vec3 SkyColor;
    uniform float FogStart;
    uniform float FogEnd;

    out vec4 fragColor;

    const float FAR = 1e9;
    const float EDGE_FADE = 6.0;
    const float PORTAL_INSET = 2e-3;

    vec3 insidePortal(vec3 p, vec3 corner, vec3 right, vec3 up) {
        vec3 q = p - corner;
        vec3 n = cross(right, up);
        float nn = dot(n, n);
        vec2 at = vec2(dot(cross(q, up), n), dot(cross(right, q), n)) / nn;
        vec2 inset = min(PORTAL_INSET / vec2(length(right), length(up)), 0.5);
        vec2 move = clamp(at, inset, 1.0 - inset) - at;
        return p + right * move.x + up * move.y;
    }

    vec3 background(vec3 d) {
        return mix(FogColor.rgb, SkyColor, smoothstep(0.0, 0.45, d.y));
    }

    vec3 unpackColor(float v) {
        float r = floor(v / 65536.0);
        float g = floor((v - r * 65536.0) / 256.0);
        return vec3(r, g, v - r * 65536.0 - g * 256.0) / 255.0;
    }

    vec2 unpackLight(float v) {
        float sky = floor(v / 256.0);
        return vec2(v - sky * 256.0, sky);
    }

    vec3 safeInverse(vec3 d) {
        vec3 s = vec3(d.x < 0.0 ? -1.0 : 1.0, d.y < 0.0 ? -1.0 : 1.0, d.z < 0.0 ? -1.0 : 1.0);
        return s / max(abs(d), vec3(1e-7));
    }

    float nearestPortal(int region, int skip, vec3 o, vec3 d, out int found) {
        float best = FAR;
        found = -1;
        ivec2 range = RegionPortals[region];
        
        for (int i = range.x; i < range.x + range.y; i++) {
            if (i == skip) continue;
            
            vec4 p0 = texelFetch(Portals, i * $PORTAL_TEXELS);
            vec4 p1 = texelFetch(Portals, i * $PORTAL_TEXELS + 1);
            vec4 p2 = texelFetch(Portals, i * $PORTAL_TEXELS + 2);
            vec3 n = cross(p1.xyz, p2.xyz);
            
            float dn = dot(d, n);
            
            if (p1.w * dn > 0.0 || abs(dn) < 1e-9) continue;
            
            float t = dot(p0.xyz - o, n) / dn;
            
            if (t < 1e-3 || t >= best) continue;
            
            vec3 q = o + d * t - p0.xyz;
            float nn = dot(n, n);
            float a = dot(cross(q, p2.xyz), n) / nn;
            float b = dot(cross(p1.xyz, q), n) / nn;
            
            if (a < -1e-4 || b < -1e-4 || a > 1.0001 || b > 1.0001) continue;
            
            best = t;
            found = i;
        }
        
        return best;
    }

    struct Surface {
        float t;
        int index;
        vec2 uv;
        float facing;
    };

    vec4 quadTexel(bool object, int i) {
        return object ? texelFetch(ObjectQuads, i) : texelFetch(Quads, i);
    }

    Surface hitFace(int index, vec4 q0, vec4 q1, vec4 q2, vec3 o, vec3 d, bool culled, float from, float to) {
        Surface s = Surface(FAR, -1, vec2(0.0), 1.0);
        vec3 n = cross(q1.xyz, q2.xyz);
        
        float dn = dot(d, n);
        float nn = dot(n, n);
        
        if (culled ? dn > -1e-9 : abs(dn) < 1e-9) return s;
        
        float t = dot(q0.xyz - o, n) / dn;
        
        if (t < from || t > to) return s;
        
        vec3 q = o + d * t - q0.xyz;
        
        float a = dot(cross(q, q2.xyz), n) / nn;
        float b = dot(cross(q1.xyz, q), n) / nn;
        
        if (a < -2e-3 || b < -2e-3) return s;
        
        if ((int(q2.w) & ${TraceMesh.TRIANGLE}) != 0 ? a + b > 1.002 : (a > 1.002 || b > 1.002)) return s;
        
        return Surface(t, index, clamp(vec2(a, b), 0.0, 1.0), abs(dn) / sqrt(nn));
    }

    vec4 surfaceTexel(bool object, vec4 q0, vec4 q1, vec4 q2, vec4 duv, Surface s, float footprint) {
        int kind = int(q2.w);
        bool triangle = (kind & ${TraceMesh.TRIANGLE}) != 0;
        bool copied = object && (kind & ${TraceMesh.BLOCK_ATLAS}) == 0;
        vec2 size = vec2(copied ? textureSize(ObjectAtlas, 0) : textureSize(Atlas, 0));

        float density = max(length(duv.xy * size) / length(q1.xyz), length(duv.zw * size) / length(q2.xyz));
        float lod = copied || (kind & 3) == ${TraceMesh.CUTOUT} ? 0.0
            : max(0.0, log2(max(1e-6, density * footprint / max(s.facing, 0.05))));

        vec2 uv = vec2(q0.w, q1.w);
        vec2 uvMin = uv + (triangle ? min(min(duv.xy, duv.zw), 0.0) : min(duv.xy, 0.0) + min(duv.zw, 0.0));
        vec2 uvMax = uv + (triangle ? max(max(duv.xy, duv.zw), 0.0) : max(duv.xy, 0.0) + max(duv.zw, 0.0));
        vec2 inset = min(0.05 * exp2(ceil(min(lod, 4.0))) / size, (uvMax - uvMin) * 0.25);
        uv = clamp(uv + duv.xy * s.uv.x + duv.zw * s.uv.y, uvMin + inset, uvMax - inset);

        vec4 texel = copied ? textureLod(ObjectAtlas, uv, 0.0) : textureLod(Atlas, uv, lod);
        int layer = kind & 3;
        if (layer == ${TraceMesh.CUTOUT} && texel.a < 0.1) return vec4(0.0);
        if (layer == ${TraceMesh.CUTOUT_MIPPED} && texel.a < 0.5) return vec4(0.0);
        if (layer != ${TraceMesh.TRANSLUCENT}) texel.a = 1.0;
        if (object) texel.a *= float((kind >> ${TraceMesh.ALPHA_SHIFT}) & 255) / 255.0;
        return texel;
    }

    // Lit colour and opacity of a face.
    vec4 shade(bool object, Surface s, float footprint) {
        int at = s.index * ${TraceMesh.TEXELS};
        vec4 q0 = quadTexel(object, at);
        vec4 q1 = quadTexel(object, at + 1);
        vec4 q2 = quadTexel(object, at + 2);
        vec4 duv = quadTexel(object, at + 3);
        vec4 texel = surfaceTexel(object, q0, q1, q2, duv, s, footprint);
        if (texel.a < 0.004) return vec4(0.0);

        vec4 colors = quadTexel(object, at + 4);
        vec4 lights = quadTexel(object, at + 5);
        vec4 weight = (int(q2.w) & ${TraceMesh.TRIANGLE}) != 0
            ? vec4(max(0.0, 1.0 - s.uv.x - s.uv.y), s.uv, 0.0)
            : vec4((1.0 - s.uv.x) * (1.0 - s.uv.y), s.uv.x * (1.0 - s.uv.y), (1.0 - s.uv.x) * s.uv.y, s.uv.x * s.uv.y);
        vec3 tint = unpackColor(colors.x) * weight.x + unpackColor(colors.y) * weight.y
            + unpackColor(colors.z) * weight.z + unpackColor(colors.w) * weight.w;
        vec2 light = unpackLight(lights.x) * weight.x + unpackLight(lights.y) * weight.y
            + unpackLight(lights.z) * weight.z + unpackLight(lights.w) * weight.w;
        return vec4(texel.rgb * tint
            * textureLod(Lightmap, clamp(light / 256.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0)), 0.0).rgb, texel.a);
    }

    bool comesNext(float t, int index, float lastT, int lastIndex, float bestT) {
        if (t < lastT - 1e-4 || t > bestT + 1e-4) return false;
        return !(t <= lastT + 1e-4 && lastIndex >= 0 && index >= lastIndex);
    }

    bool reachesBox(vec3 low, vec3 high, vec3 o, vec3 inv, float limit) {
        vec3 a = (low - o) * inv;
        vec3 b = (high - o) * inv;
        vec3 near = min(a, b);
        vec3 far = max(a, b);
        return max(max(near.x, near.y), max(near.z, 0.0)) <= min(min(far.x, far.y), min(far.z, limit));
    }

    Surface nextObject(int region, vec3 o, vec3 d, vec3 inv, float lastT, int lastIndex, float limit, float travelled, float pixel, bool first) {
        Surface best = Surface(limit, -1, vec2(0.0), 1.0);
        ivec4 range = RegionObjects[region];
        int node = HideSelf || (first && HideNearSelf) ? range.y : range.x;

        while (node < range.z) {
            vec4 low = texelFetch(Objects, node);
            vec4 high = texelFetch(Objects, node + 1);
            if (!reachesBox(low.xyz, high.xyz, o, inv, best.t)) { node = int(low.w); continue; }
            node += 2;
            if (high.w < 0.0) continue;

            vec4 placed = texelFetch(Objects, int(high.w));
            int clusters = int(texelFetch(Objects, int(high.w) + 1).x);
            vec3 local = o - placed.xyz;

            for (int c = 0; c < clusters; c++) {
                vec4 a = texelFetch(Objects, int(placed.w) + c * 2);
                vec4 b = texelFetch(Objects, int(placed.w) + c * 2 + 1);
                if (!reachesBox(a.xyz, b.xyz, local, inv, best.t)) continue;

                for (int i = int(a.w); i < int(a.w) + int(b.w); i++) {
                    vec4 q0 = texelFetch(ObjectQuads, i * ${TraceMesh.TEXELS});
                    vec4 q1 = texelFetch(ObjectQuads, i * ${TraceMesh.TEXELS} + 1);
                    vec4 q2 = texelFetch(ObjectQuads, i * ${TraceMesh.TEXELS} + 2);
                    Surface s = hitFace(i, q0, q1, q2, local, d, (int(q2.w) & ${TraceMesh.NO_CULL}) == 0,
                        max(0.0, lastT - 1e-4), best.t + 1e-4);
                    if (s.index < 0 || s.t >= limit || !comesNext(s.t, i, lastT, lastIndex, best.t)) continue;
                    vec4 duv = texelFetch(ObjectQuads, i * ${TraceMesh.TEXELS} + 3);
                    if (surfaceTexel(true, q0, q1, q2, duv, s, (travelled + s.t) * pixel).a < 0.004) continue;
                    best = s;
                }
            }
        }
        return best;
    }

    void main() {
        vec3 d = normalize(RayDir * vec3(screenPos, 1.0));
        float pixel = max(length(dFdx(d)), length(dFdy(d)));

        float facing = dot(d, StartPlane.xyz);
        float travelled = abs(facing) < 1e-6 ? 0.0 : max(0.0, (StartPlane.w - dot(RayOrigin, StartPlane.xyz)) / facing);
        vec3 o = insidePortal(RayOrigin + d * travelled, StartCorner, StartRight, StartUp);

        int region = StartRegion;
        int skip = StartPortal;
        int steps = 0;
        vec3 color = vec3(0.0);
        float through = 1.0;
        bool done = false;

        for (int hop = 0; hop < MaxHops && !done; hop++) {
            int portal;
            float tPortal = nearestPortal(region, skip, o, d, portal);

            vec3 inv = safeInverse(d);
            vec3 ahead = step(0.0, inv);
            ivec4 cells = RegionCells[region];
            ivec3 cell = ivec3(floor(o + d * 1e-3));
            float tEnter = 0.0;
            bool crossed = false;
            Surface object = nextObject(region, o, d, inv, 0.0, -1, tPortal, travelled, pixel, hop == 0);

            while (true) {
                if (tEnter >= tPortal - 1e-3) { crossed = true; break; }
                if (any(lessThan(cell, ivec3(0))) || any(greaterThanEqual(cell, cells.yzw))) break;
                if (++steps > MaxSteps) break;

                uint value = texelFetch(Cells, cells.x + cell.x + cells.y * (cell.z + cells.w * cell.y)).r;
                int count = int(value & 255u);
                int data = int(value >> 8);

                if (value == 0u) {
                    if (tEnter > 1.75) { through = 0.0; done = true; break; }
                    data = 1;
                }

                int reach = count > 0 ? 1 : data;
                ivec3 lo = cell - reach + 1;
                ivec3 hi = cell + reach;
                vec3 sides = (mix(vec3(lo), vec3(hi), ahead) - o) * inv;
                float tExit = min(sides.x, min(sides.y, sides.z));

                Surface block = Surface(tEnter == 0.0 ? 0.0 : tEnter - 2e-3, -1, vec2(0.0), 1.0);

                bool occupied = count > 0 || (object.index >= 0 && object.t <= tExit);
                for (int layer = 0; occupied && layer < 12; layer++) {
                    Surface next = Surface(FAR, -1, vec2(0.0), 1.0);
                    
                    for (int i = data; i < data + count; i++) {
                        vec4 q0 = texelFetch(Quads, i * ${TraceMesh.TEXELS});
                        vec4 q1 = texelFetch(Quads, i * ${TraceMesh.TEXELS} + 1);
                        vec4 q2 = texelFetch(Quads, i * ${TraceMesh.TEXELS} + 2);
                        
                        Surface s = hitFace(i, q0, q1, q2, o, d, true, block.t - 1e-4, min(tExit + 2e-3, next.t + 1e-4));
                        
                        if (s.index < 0 || !comesNext(s.t, i, block.t, block.index, next.t)) continue;
                        
                        next = s;
                    }
                    
                    if (next.t >= tPortal - 5e-3 / max(next.facing, 0.05)) next.index = -1;

                    bool onObject = object.index >= 0 && object.t <= (next.index < 0 ? tExit : next.t);
                    if (!onObject && next.index < 0) break;

                    Surface seen = onObject ? object : next;
                    float dist = travelled + seen.t;
                    vec4 lit = shade(onObject, seen, dist * pixel);

                    if (lit.a > 0.0) {
                        vec3 local = o + d * seen.t;
                        vec3 margin = min(local, vec3(cells.yzw) - local);
                        float clear = smoothstep(0.0, EDGE_FADE, min(margin.x, min(margin.y, margin.z)));
                        clear *= 1.0 - smoothstep(FogStart, FogEnd, dist) * FogColor.a;
                        clear *= 1.0 - smoothstep(HopFadeStart, float(MaxHops), float(hop + 1));

                        color += through * lit.a * mix(background(d), lit.rgb, clear);
                        through *= 1.0 - lit.a;
                        if (through < 0.01) { through = 0.0; done = true; break; }
                    }

                    if (onObject) object = nextObject(region, o, d, inv, object.t, object.index, tPortal, travelled, pixel, hop == 0);
                    else block = Surface(max(block.t, next.t), next.index, next.uv, next.facing);
                }
                if (done) break;

                if (tExit >= tPortal - 1e-3) { crossed = true; break; }

                ivec3 next = clamp(ivec3(floor(o + d * tExit)), lo, hi - 1);

                if (sides.x <= tExit) next.x = inv.x > 0.0 ? hi.x : lo.x - 1;
                else if (sides.y <= tExit) next.y = inv.y > 0.0 ? hi.y : lo.y - 1;
                else if (sides.z <= tExit) next.z = inv.z > 0.0 ? hi.z : lo.z - 1;
                cell = next;
                
                tEnter = max(tExit, 1e-6);
            }

            if (done || !crossed) break;

            vec4 p0 = texelFetch(Portals, portal * $PORTAL_TEXELS);
            
            if (p0.w < 0.0) break;
            
            vec4 r0 = texelFetch(Portals, portal * $PORTAL_TEXELS + 3);
            vec4 r1 = texelFetch(Portals, portal * $PORTAL_TEXELS + 4);
            vec4 r2 = texelFetch(Portals, portal * $PORTAL_TEXELS + 5);
            vec4 p1 = texelFetch(Portals, portal * $PORTAL_TEXELS + 1);
            vec4 p2 = texelFetch(Portals, portal * $PORTAL_TEXELS + 2);
            
            vec4 hit = vec4(insidePortal(o + d * tPortal, p0.xyz, p1.xyz, p2.xyz), 1.0);
            
            skip = int(p2.w);
            region = int(p0.w);
            
            o = vec3(dot(r0, hit), dot(r1, hit), dot(r2, hit));
            
            d = normalize(vec3(dot(r0.xyz, d), dot(r1.xyz, d), dot(r2.xyz, d)));
            
            travelled += tPortal;
        }

        fragColor = vec4(color + through * background(d), 1.0);
    }
"""

    class Frame(
        val cells: Int, val quads: Int, val portals: Int, val atlas: Int, val lightmap: Int,
        val rayDir: FloatArray, val rayOrigin: Vector3f, val startPlane: FloatArray,
        val startCorner: Vec3, val startRight: Vec3, val startUp: Vec3,
        val startRegion: Int, val startPortal: Int, val maxHops: Int, val maxSteps: Int,
        val regionCells: IntArray, val regionPortals: IntArray,
        val objects: Int, val objectQuads: Int, val objectAtlas: Int, val regionObjects: IntArray, val hideSelf: Boolean,
        val hideNearSelf: Boolean,
        val fogColor: FloatArray, val skyColor: FloatArray, val fogStart: Float, val fogEnd: Float,
    )

    private var program = 0
    private var vao = 0
    private var vbo = 0
    private val locations = HashMap<String, Int>()

    var failed = false
        private set

    private fun at(name: String) = locations.getOrPut(name) { GL20.glGetUniformLocation(program, name) }

    private fun vector(name: String, v: Vec3) =
        GL20.glUniform3f(at(name), v.x.toFloat(), v.y.toFloat(), v.z.toFloat())

    private fun compile(type: Int, source: String): Int {
        val shader = GL20.glCreateShader(type)
        GL20.glShaderSource(shader, source.trimIndent().trim())
        GL20.glCompileShader(shader)
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            logger.error("[portal] trace shader failed to compile: {}", GL20.glGetShaderInfoLog(shader))
            GL20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    fun ensure(): Boolean {
        if (program != 0) return true
        if (failed) return false

        val vs = compile(GL20.GL_VERTEX_SHADER, VERTEX)
        val fs = compile(GL20.GL_FRAGMENT_SHADER, FRAGMENT)
        if (vs == 0 || fs == 0) {
            if (vs != 0) GL20.glDeleteShader(vs)
            if (fs != 0) GL20.glDeleteShader(fs)
            failed = true
            return false
        }

        val p = GL20.glCreateProgram()
        GL20.glAttachShader(p, vs)
        GL20.glAttachShader(p, fs)
        GL20.glBindAttribLocation(p, 0, "aPos")
        GL30.glBindFragDataLocation(p, 0, "fragColor")
        GL20.glLinkProgram(p)
        GL20.glDeleteShader(vs)
        GL20.glDeleteShader(fs)
        if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            logger.error("[portal] trace shader failed to link: {}", GL20.glGetProgramInfoLog(p))
            GL20.glDeleteProgram(p)
            failed = true
            return false
        }
        program = p

        vao = GL30.glGenVertexArrays()
        vbo = GL15.glGenBuffers()
        GL30.glBindVertexArray(vao)
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo)
        GL20.glEnableVertexAttribArray(0)
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 12, 0L)
        GL30.glBindVertexArray(0)
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0)
        BufferUploader.invalidate()
        return true
    }

    private fun bindBuffer(unit: Int, texture: Int) {
        RenderSystem.activeTexture(GL13.GL_TEXTURE0 + unit)
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, texture)
    }

    fun draw(poly: List<Vector3f>, depthBias: Float, f: Frame): Boolean {
        if (poly.size < 3 || !ensure()) return false

        val data = MemoryUtil.memAllocFloat(poly.size * 3)
        try {
            for (v in poly) data.put(v.x).put(v.y).put(v.z - depthBias)
            data.flip()

            RenderSystem.activeTexture(GL13.GL_TEXTURE0 + LIGHT_UNIT)
            RenderSystem.bindTexture(f.lightmap)
            bindBuffer(CELL_UNIT, f.cells)
            bindBuffer(QUAD_UNIT, f.quads)
            bindBuffer(PORTAL_UNIT, f.portals)
            bindBuffer(OBJECT_UNIT, f.objects)
            bindBuffer(OBJECT_QUAD_UNIT, f.objectQuads)
            RenderSystem.activeTexture(GL13.GL_TEXTURE0 + OBJECT_ATLAS_UNIT)
            RenderSystem.bindTexture(f.objectAtlas)
            RenderSystem.activeTexture(GL13.GL_TEXTURE0)
            RenderSystem.bindTexture(f.atlas)

            GL30.glBindVertexArray(vao)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo)
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STREAM_DRAW)

            GL20.glUseProgram(program)
            GL20.glUniform1i(at("Atlas"), 0)
            GL20.glUniform1i(at("Lightmap"), LIGHT_UNIT)
            GL20.glUniform1i(at("Cells"), CELL_UNIT)
            GL20.glUniform1i(at("Quads"), QUAD_UNIT)
            GL20.glUniform1i(at("Portals"), PORTAL_UNIT)
            GL20.glUniform1i(at("Objects"), OBJECT_UNIT)
            GL20.glUniform1i(at("ObjectQuads"), OBJECT_QUAD_UNIT)
            GL20.glUniform1i(at("ObjectAtlas"), OBJECT_ATLAS_UNIT)
            GL20.glUniform4iv(at("RegionObjects[0]"), f.regionObjects)
            GL20.glUniform1i(at("HideSelf"), if (f.hideSelf) 1 else 0)
            GL20.glUniform1i(at("HideNearSelf"), if (f.hideNearSelf) 1 else 0)

            GL20.glUniformMatrix3fv(at("RayDir"), false, f.rayDir)
            GL20.glUniform3f(at("RayOrigin"), f.rayOrigin.x, f.rayOrigin.y, f.rayOrigin.z)
            GL20.glUniform4fv(at("StartPlane"), f.startPlane)
            vector("StartCorner", f.startCorner)
            vector("StartRight", f.startRight)
            vector("StartUp", f.startUp)
            GL20.glUniform1i(at("StartRegion"), f.startRegion)
            GL20.glUniform1i(at("StartPortal"), f.startPortal)
            GL20.glUniform1i(at("MaxHops"), f.maxHops)
            GL20.glUniform1i(at("MaxSteps"), f.maxSteps)
            GL20.glUniform1f(at("HopFadeStart"), f.maxHops * HOP_FADE_FROM)
            GL20.glUniform4iv(at("RegionCells[0]"), f.regionCells)
            GL20.glUniform2iv(at("RegionPortals[0]"), f.regionPortals)

            GL20.glUniform4fv(at("FogColor"), f.fogColor)
            GL20.glUniform3fv(at("SkyColor"), f.skyColor)
            GL20.glUniform1f(at("FogStart"), f.fogStart)
            GL20.glUniform1f(at("FogEnd"), f.fogEnd)

            GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, poly.size)

            GL30.glBindVertexArray(0)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0)
            GL20.glUseProgram(0)
        } finally {
            for (unit in intArrayOf(CELL_UNIT, QUAD_UNIT, PORTAL_UNIT, OBJECT_UNIT, OBJECT_QUAD_UNIT)) bindBuffer(unit, 0)
            RenderSystem.activeTexture(GL13.GL_TEXTURE0)
            MemoryUtil.memFree(data)
        }

        BufferUploader.invalidate()
        GameRenderer.getPositionTexShader()?.clear()
        return true
    }

    private const val LIGHT_UNIT = 2
    private const val CELL_UNIT = 3
    private const val QUAD_UNIT = 4
    private const val PORTAL_UNIT = 5
    private const val OBJECT_UNIT = 6
    private const val OBJECT_QUAD_UNIT = 7
    private const val OBJECT_ATLAS_UNIT = 8
    private const val HOP_FADE_FROM = 0.7f
}