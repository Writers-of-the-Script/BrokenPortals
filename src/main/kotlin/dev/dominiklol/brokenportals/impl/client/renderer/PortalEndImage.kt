package dev.dominiklol.brokenportals.impl.client.renderer

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.platform.GlStateManager
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.logging.LogUtils
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.block.PortalMask
import dev.dominiklol.brokenportals.api.PortalTransform
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.world.phys.Vec3
import org.joml.Matrix3d
import org.joml.Matrix4d
import org.joml.Matrix4f
import org.joml.Vector2d
import org.joml.Vector3f
import org.joml.Vector3d
import org.joml.Vector4d
import org.lwjgl.opengl.*
import org.lwjgl.system.MemoryUtil
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object PortalEndImage {
    private const val MAX_REMEMBERED = 4
    private const val KEEP_FRAMES = 120
    private const val EDGE_PIXELS = 1.5f

    private val logger = LogUtils.getLogger()

    private class Remembered(val image: TextureTarget) {
        var quad: Matrix3d? = null
        var last: Matrix3d? = null
        var nextLast: Matrix3d? = null
        var takenDepth = 0
        var bounds = FloatArray(4)
        var wantedAt = 0
        var takenAt = -1

        var endDepth = 0
        var nextEndDepth = 0
    }

    private val remembered = LinkedHashMap<Long, Remembered>()
    private var scratch: TextureTarget? = null
    private var program = 0
    private var vao = 0
    private var vbo = 0
    private var uToPlane = -1
    private var uToImage = -1
    private var uDeeper = -1
    private var uPixel = -1
    private var uMargin = -1
    private var uInset = -1
    private var uMarkedHoles = -1
    private var uBounds = -1
    private var uImage = -1
    private var uMaskKind = -1
    private var uMaskSize = -1
    private var uMaskImage = -1
    private var uPlaneToMask = -1
    private var uExact = -1
    private var uThrough = -1
    private var uRoomToImage = -1
    private var uEye = -1
    private var uDepthImage = -1
    private var depthImage = 0
    private var depthWidth = 0
    private var depthHeight = 0
    private var failed = false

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
    uniform mat3 ToPlane;
    uniform mat3 ToImage;
    uniform mat3 Deeper;
    uniform vec2 Pixel;
    uniform vec2 Margin;
    uniform vec2 Inset;
    uniform vec4 Bounds;
    uniform sampler2D Image;
    uniform bool MarkedHoles;
    uniform int MaskKind;
    uniform mat3 PlaneToMask;
    uniform int MaskSize;
    uniform sampler2D MaskImage;
    uniform bool Exact;
    uniform mat4 Through;
    uniform mat4 RoomToImage;
    uniform vec3 Eye;
    uniform sampler2D DepthImage;
    out vec4 fragColor;

    bool closed(vec2 plane) {
        if (MaskKind == 0) return false;
        vec3 q = PlaneToMask * vec3(plane, 1.0);
        vec2 uv = clamp(q.xy / q.z, 0.0, 1.0);

        if (MaskKind == 1) {
            ivec2 pixel = min(ivec2(uv * float(MaskSize)), ivec2(MaskSize - 1));
            int index = pixel.y * MaskSize + pixel.x;
            int address = index >> 3;
            int stride = textureSize(MaskImage, 0).x;
            int bits = int(texelFetch(MaskImage, ivec2(address % stride, address / stride), 0).r * 255.0 + 0.5);
            return (bits & (1 << (index & 7))) == 0;
        }

        ivec2 size = textureSize(MaskImage, 0);
        vec4 value = texelFetch(MaskImage, min(ivec2(uv * vec2(size)), size - 1), 0);
        return value.a < 0.5 || dot(value.rgb, vec3(0.299, 0.587, 0.114)) < 0.5;
    }

    vec2 apply(mat3 m, vec2 p) {
        vec3 q = m * vec3(p, 1.0);
        return q.xy / q.z;
    }

    vec2 onImage(vec2 p) {
        return clamp(apply(ToImage, clamp(p, Inset, 1.0 - Inset)) * 0.5 + 0.5, Bounds.xy, Bounds.zw);
    }

    vec4 pixelAt(vec2 p) {
        return texelFetch(Image, ivec2(onImage(p) * vec2(textureSize(Image, 0))), 0);
    }

    vec4 wallAt(vec2 p) {
        vec4 color = pixelAt(p);
        if (color.a >= 0.5) return color;
        vec2 image = clamp(apply(ToImage, clamp(p, 0.0, 1.0)) * 0.5 + 0.5, Bounds.xy, Bounds.zw);
        return texelFetch(Image, ivec2(image * vec2(textureSize(Image, 0))), 0);
    }

    bool open(vec2 p, vec2 next) {
        if (any(lessThan(next, -Margin)) || any(greaterThan(next, 1.0 + Margin)) || closed(next)) return false;
        return !MarkedHoles || pixelAt(p).a < 0.5;
    }

    vec3 inRoom(vec3 p) {
        vec4 q = RoomToImage * vec4(p, 1.0);
        vec3 at = q.xyz / q.w * 0.5 + 0.5;
        return vec3(clamp(at.xy, Bounds.xy, Bounds.zw), at.z);
    }

    vec4 colorAt(vec2 image) {
        return texelFetch(Image, ivec2(image * vec2(textureSize(Image, 0))), 0);
    }

    bool behind(vec3 image) {
        return image.z > texelFetch(DepthImage, ivec2(image.xy * vec2(textureSize(DepthImage, 0))), 0).r;
    }

    vec4 follow(vec2 at) {
        vec3 dir = vec3(at, 0.0) - Eye;
        dir /= max(max(abs(dir.x), abs(dir.y)), abs(dir.z));
        vec3 from = vec3(at, 0.0);
        float end = -1.0;
        bool masked = false;

        for (int i = 0; i < 1024; i++) {
            from = (Through * vec4(from.xy, 0.0, 1.0)).xyz;
            dir = (Through * vec4(dir, 0.0)).xyz;
            end = -from.z / dir.z;
            if (!(end > 0.0) || end > 1e6) {
                end = -1.0;
                break;
            }
            vec2 next = from.xy + dir.xy * end;
            if (any(lessThan(next, vec2(0.0))) || any(greaterThan(next, vec2(1.0)))) break;
            if (closed(next)) {
                masked = true;
                break;
            }
            if (colorAt(inRoom(vec3(clamp(next, Margin, 1.0 - Margin), 0.0)).xy).a >= 0.5) break;
            from = vec3(next, 0.0);
        }
        if (end < 0.0) end = 8.0;

        vec4 seen = vec4(0.0);
        float before = 0.0;
        for (int i = 1; i <= 40; i++) {
            float t = i <= 28 ? end * float(i) / 28.0 : end * exp2(float(i - 28) * 0.5);
            vec3 image = inRoom(from + dir * t);
            if (behind(image)) {
                float hit = t;
                for (int j = 0; j < 6; j++) {
                    float middle = (before + hit) * 0.5;
                    if (behind(inRoom(from + dir * middle))) hit = middle;
                    else before = middle;
                }
                vec4 color = colorAt(inRoom(from + dir * hit).xy);
                if (masked) return vec4(color.rgb, 1.0);
                return color.a >= 0.5 || seen.a == 0.0 ? color : seen;
            }
            vec4 color = colorAt(image.xy);
            if (color.a >= 0.5) seen = color;
            else if (masked && i > 28) seen = vec4(color.rgb, 1.0);
            before = t;
        }
        return seen;
    }

    void exact() {
        vec3 sum = vec3(0.0);
        vec3 rest = vec3(0.0);
        float walls = 0.0;
        float others = 0.0;
        for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) {
            vec2 offset = (vec2(float(i), float(j)) + 0.5) / 4.0 - 0.5;
            vec4 color = follow(clamp(apply(ToPlane, screenPos + Pixel * offset), 0.0, 1.0));
            if (color.a >= 0.9) {
                sum += color.rgb;
                walls += 1.0;
            } else if (color.a >= 0.5) {
                rest += color.rgb;
                others += 1.0;
            }
        }
        if (walls + others == 0.0) fragColor = vec4(wallAt(apply(ToPlane, screenPos)).rgb, 1.0);
        else fragColor = vec4(walls > 0.0 ? sum / walls : rest / others, 1.0);
    }

    void main() {
        if (!((ToPlane * vec3(screenPos, 1.0)).z > 0.0)) discard;

        vec2 at = apply(ToPlane, screenPos);
        vec2 atX = apply(ToPlane, screenPos + vec2(Pixel.x, 0.0));
        vec2 atY = apply(ToPlane, screenPos + vec2(0.0, Pixel.y));
        if (closed(at)) discard;
        if (Exact) {
            exact();
            return;
        }

        for (int i = 0; i < 1024; i++) {
            vec2 next = apply(Deeper, at);
            if (!open(at, next)) break;
            at = next;
            atX = apply(Deeper, atX);
            atY = apply(Deeper, atY);
        }

        vec2 dx = atX - at;
        vec2 dy = atY - at;
        vec3 sum = vec3(0.0);
        vec3 rest = vec3(0.0);
        float walls = 0.0;
        for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) {
            vec2 tap = at + dx * ((float(i) + 0.5) / 4.0 - 0.5) + dy * ((float(j) + 0.5) / 4.0 - 0.5);
            for (int k = 0; k < 32; k++) {
                vec2 next = apply(Deeper, tap);
                if (!open(tap, next)) break;
                tap = next;
            }
            vec4 color = MarkedHoles ? wallAt(tap) : vec4(texture(Image, onImage(tap)).rgb, 1.0);

            if (color.a < 0.9) rest += color.rgb;
            else {
                sum += color.rgb;
                walls += 1.0;
            }
        }
        fragColor = vec4(walls > 0.0 ? sum / walls : rest / 16.0, 1.0);
    }
"""

    fun quad(corners: List<Vec3>, eye: Vec3, view: Matrix4f, projection: Matrix4f): Matrix3d {
        val pv = Matrix4d(projection).mul(Matrix4d(view))
        fun map(v: Vec3, w: Double) = pv.transform(Vector4d(v.x, v.y, v.z, w))
        val right = map(corners[1].subtract(corners[0]), 0.0)
        val up = map(corners[3].subtract(corners[0]), 0.0)
        val origin = map(corners[0].subtract(eye), 1.0)
        return Matrix3d(right.x, right.y, right.w, up.x, up.y, up.w, origin.x, origin.y, origin.w)
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GL20.glCreateShader(type)
        GL20.glShaderSource(shader, source.trimIndent().trim())
        GL20.glCompileShader(shader)
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            logger.error("[portal] end image shader failed to compile: {}", GL20.glGetShaderInfoLog(shader))
            GL20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun ensure(): Boolean {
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
            logger.error("[portal] end image shader failed to link: {}", GL20.glGetProgramInfoLog(p))
            GL20.glDeleteProgram(p)
            failed = true
            return false
        }
        program = p
        uToPlane = GL20.glGetUniformLocation(p, "ToPlane")
        uToImage = GL20.glGetUniformLocation(p, "ToImage")
        uDeeper = GL20.glGetUniformLocation(p, "Deeper")
        uPixel = GL20.glGetUniformLocation(p, "Pixel")
        uMargin = GL20.glGetUniformLocation(p, "Margin")
        uInset = GL20.glGetUniformLocation(p, "Inset")
        uMarkedHoles = GL20.glGetUniformLocation(p, "MarkedHoles")
        uBounds = GL20.glGetUniformLocation(p, "Bounds")
        uImage = GL20.glGetUniformLocation(p, "Image")
        uMaskKind = GL20.glGetUniformLocation(p, "MaskKind")
        uMaskSize = GL20.glGetUniformLocation(p, "MaskSize")
        uMaskImage = GL20.glGetUniformLocation(p, "MaskImage")
        uPlaneToMask = GL20.glGetUniformLocation(p, "PlaneToMask")
        uExact = GL20.glGetUniformLocation(p, "Exact")
        uThrough = GL20.glGetUniformLocation(p, "Through")
        uRoomToImage = GL20.glGetUniformLocation(p, "RoomToImage")
        uEye = GL20.glGetUniformLocation(p, "Eye")
        uDepthImage = GL20.glGetUniformLocation(p, "DepthImage")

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

    private fun imageLike(source: RenderTarget, current: TextureTarget?): TextureTarget {
        val image = current ?: TextureTarget(source.width, source.height, false, Minecraft.ON_OSX)
        if (image.width != source.width || image.height != source.height) {
            image.resize(source.width, source.height, Minecraft.ON_OSX)
        }
        image.setFilterMode(GL11.GL_LINEAR)
        return image
    }

    private fun copy(source: RenderTarget, image: RenderTarget, rect: IntArray) {
        RenderSystem.disableScissor()

        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, source.frameBufferId)
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, image.frameBufferId)

        val x1 = rect[0] + rect[2]
        val y1 = rect[1] + rect[3]

        GlStateManager._glBlitFrameBuffer(
            rect[0], rect[1], x1, y1, rect[0], rect[1], x1, y1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST
        )
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0)
    }

    private fun copyDepth(source: RenderTarget, rect: IntArray) {
        val unit = GlStateManager._getActiveTexture()
        RenderSystem.activeTexture(GL13.GL_TEXTURE1)
        val previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)

        if (depthImage == 0) depthImage = GL11.glGenTextures()

        GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthImage)

        if (depthWidth != source.width || depthHeight != source.height) {
            depthWidth = source.width
            depthHeight = source.height
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24, depthWidth, depthHeight, 0,
                GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, null as java.nio.ByteBuffer?)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE)
        }

        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, source.frameBufferId)
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, rect[0], rect[1], rect[0], rect[1], rect[2], rect[3])
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous)
        RenderSystem.activeTexture(unit)
    }

    class Rays(val through: FloatArray, val roomToImage: FloatArray, val eye: FloatArray)

    fun rays(corners: List<Vec3>, transform: PortalTransform, eye: Vec3, rotation: Matrix4f, projection: Matrix4f): Rays? {
        val origin = corners[0]
        val right = corners[1].subtract(origin)
        val up = corners[3].subtract(origin)
        val away = right.cross(up).normalize().scale(right.length())

        fun matrix(x: Vec3, y: Vec3, z: Vec3, at: Vec3) = Matrix4d(
            x.x, x.y, x.z, 0.0, y.x, y.y, y.z, 0.0, z.x, z.y, z.z, 0.0, at.x, at.y, at.z, 1.0,
        )

        val toPlane = matrix(right, up, away, Vec3.ZERO).invert()
        val through = Matrix4d(toPlane).mul(matrix(transform.vector(right), transform.vector(up), transform.vector(away),
            transform.point(origin).subtract(origin)))
        val roomToImage = Matrix4d(projection).mul(Matrix4d(rotation)).mul(matrix(right, up, away, origin.subtract(eye)))
        val from = toPlane.transform(Vector4d(eye.x - origin.x, eye.y - origin.y, eye.z - origin.z, 1.0))

        fun floats(m: Matrix4d) = m.get(FloatArray(16))
        val out = Rays(floats(through), floats(roomToImage), floatArrayOf(from.x.toFloat(), from.y.toFloat(), from.z.toFloat()))
        return out.takeIf { r -> (r.through + r.roomToImage + r.eye).all { it.isFinite() } }
    }

    fun boundsOf(rect: IntArray, target: RenderTarget): FloatArray {
        val w = target.width.toFloat()
        val h = target.height.toFloat()
        return floatArrayOf(
            (rect[0] + 0.5f) / w, (rect[1] + 0.5f) / h, (rect[0] + rect[2] - 0.5f) / w, (rect[1] + rect[3] - 0.5f) / h
        )
    }

    private fun floats(m: Matrix3d): FloatArray? {
        val values = doubleArrayOf(m.m00(), m.m01(), m.m02(), m.m10(), m.m11(), m.m12(), m.m20(), m.m21(), m.m22())
        val largest = values.maxOf { abs(it) }
        if (!largest.isFinite() || largest <= 0.0) return null
        return FloatArray(9) { (values[it] / largest).toFloat() }
    }

    fun box(quad: Matrix3d): FloatArray? {
        val out = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (a in 0..1) for (b in 0..1) {
            val p = quad.transform(Vector3d(a.toDouble(), b.toDouble(), 1.0))
            if (p.z <= 1e-6) return null
            val x = (p.x / p.z).toFloat()
            val y = (p.y / p.z).toFloat()
            out[0] = min(out[0], x)
            out[1] = min(out[1], y)
            out[2] = max(out[2], x)
            out[3] = max(out[3], y)
        }
        return out
    }

    private fun corners(quad: Matrix3d, width: Int, height: Int): List<Vector2d>? = listOf(0 to 0, 1 to 0, 1 to 1, 0 to 1).map { [x, y] ->
        val p = quad.transform(Vector3d(x.toDouble(), y.toDouble(), 1.0))
        if (p.z <= 1e-6) return null
        Vector2d(p.x / p.z * 0.5 * width, p.y / p.z * 0.5 * height)
    }

    fun wallShare(entrance: Matrix3d, next: Matrix3d, width: Int, height: Int): Float {
        fun around(quad: Matrix3d): Double? =
            corners(quad, width, height)?.let { c -> c.indices.sumOf { c[it].distance(c[(it + 1) % 4]) } }
        val outer = around(entrance) ?: return 0f
        val inner = around(next) ?: return 0f
        return ((1.0 - inner / max(1e-6, outer)) * 0.5).coerceIn(0.0, 0.5).toFloat()
    }

    fun thinnestWall(entrance: Matrix3d, next: Matrix3d, width: Int, height: Int): Float {
        val outer = corners(entrance, width, height) ?: return 0f
        val inner = corners(next, width, height) ?: return 0f
        val middle = outer.fold(Vector2d()) { sum, c -> sum.add(c) }.mul(0.25)
        return outer.indices.mapNotNull { i ->
            val a = outer[i]
            val edge = Vector2d(outer[(i + 1) % 4]).sub(a)
            if (edge.lengthSquared() < 1e-12) return@mapNotNull null
            val inward = Vector2d(-edge.y, edge.x).normalize()
            if (Vector2d(middle).sub(a).dot(inward) < 0.0) inward.negate()
            inner.minOf { Vector2d(it).sub(a).dot(inward) }.takeIf { it > 0.0 }
        }.minOrNull()?.toFloat() ?: 0f
    }

    fun onScreen(quad: Matrix3d): Boolean = box(quad)?.all { abs(it) <= 1f } == true

    fun draw(
        poly: List<Vector3f>, last: Matrix3d, picture: Matrix3d, next: Matrix3d, image: RenderTarget, bounds: FloatArray,
        mask: PortalMaskProjection?, markedHoles: Boolean = false, rays: Rays? = null,
    ): Boolean {
        if (poly.size < 3 || !ensure()) return false
        val toPlane = floats(Matrix3d(last).invert()) ?: return false
        val toImage = floats(picture) ?: return false
        val deeper = floats(Matrix3d(next).invert().mul(picture)) ?: return false
        val toMask = if (mask == null) null else {
            val m = mask.inverse
            floats(Matrix3d(
                m[0].toDouble(), m[1].toDouble(), m[2].toDouble(), m[3].toDouble(), m[4].toDouble(), m[5].toDouble(),
                m[6].toDouble(), m[7].toDouble(), m[8].toDouble(),
            ).mul(last)) ?: return false
        }

        val wall = wallShare(picture, next, image.width, image.height)

        fun edge(quad: Matrix3d): Float? {
            val b = box(quad) ?: return null
            val x = EDGE_PIXELS / max(1f, (b[2] - b[0]) * 0.5f * image.width)
            val y = EDGE_PIXELS / max(1f, (b[3] - b[1]) * 0.5f * image.height)
            return min(if (wall > 0f) wall * 0.25f else 0.25f, max(x, y))
        }

        val margin = edge(next) ?: return false
        val inset = edge(picture) ?: 0f

        val data = MemoryUtil.memAllocFloat(poly.size * 3)
        try {
            for (v in poly) {
                data.put(v.x).put(v.y).put((v.z - PortalRenderer.PORTAL_NDC_DEPTH_BIAS).coerceIn(-1f, 1f))
            }
            data.flip()
            GL30.glBindVertexArray(vao)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo)
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STREAM_DRAW)

            RenderSystem.activeTexture(GL13.GL_TEXTURE2)
            val previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
            if (mask != null) {
                RenderSystem.bindTexture(
                    when (val source = mask.source) {
                        is PortalMask.Image -> Minecraft.getInstance().textureManager.getTexture(source.id).id
                        is PortalMask.Custom -> PortalMaskTextures.texture(source)
                    }
                )
            }

            RenderSystem.activeTexture(GL13.GL_TEXTURE1)
            val previousDepth = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
            if (rays != null) GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthImage)

            RenderSystem.activeTexture(GL13.GL_TEXTURE0)
            RenderSystem.bindTexture(image.colorTextureId)
            GL20.glUseProgram(program)
            GL20.glUniform1i(uImage, 0)
            GL20.glUniform1i(uMaskImage, 2)
            GL20.glUniform1i(uDepthImage, 1)
            GL20.glUniform1i(uExact, if (rays != null) 1 else 0)

            if (rays != null) {
                GL20.glUniformMatrix4fv(uThrough, false, rays.through)
                GL20.glUniformMatrix4fv(uRoomToImage, false, rays.roomToImage)
                GL20.glUniform3fv(uEye, rays.eye)
            }

            val custom = mask?.source as? PortalMask.Custom

            GL20.glUniform1i(uMaskKind, if (mask == null) 0 else if (custom != null) 1 else 2)

            if (custom != null) GL20.glUniform1i(uMaskSize, custom.size)
            if (toMask != null) GL20.glUniformMatrix3fv(uPlaneToMask, false, toMask)

            GL20.glUniformMatrix3fv(uToPlane, false, toPlane)
            GL20.glUniformMatrix3fv(uToImage, false, toImage)
            GL20.glUniformMatrix3fv(uDeeper, false, deeper)
            GL20.glUniform2f(uPixel, 2f / image.width, 2f / image.height)
            GL20.glUniform2f(uMargin, margin, margin)
            GL20.glUniform2f(uInset, inset, inset)
            GL20.glUniform1i(uMarkedHoles, if (markedHoles) 1 else 0)
            GL20.glUniform4fv(uBounds, bounds)
            GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, poly.size)
            GL20.glUseProgram(0)
            GL30.glBindVertexArray(0)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0)

            RenderSystem.activeTexture(GL13.GL_TEXTURE1)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previousDepth)
            RenderSystem.activeTexture(GL13.GL_TEXTURE2)
            RenderSystem.bindTexture(previous)
            RenderSystem.activeTexture(GL13.GL_TEXTURE0)
        } finally {
            MemoryUtil.memFree(data)
        }
        BufferUploader.invalidate()
        GameRenderer.getPositionTexShader()?.clear()
        return true
    }

    fun copyOf(target: RenderTarget, rect: IntArray, depth: Boolean = false): RenderTarget {
        if (depth) copyDepth(target, rect)
        val image = imageLike(target, scratch).also { scratch = it }
        copy(target, image, rect)
        return image
    }

    fun remember(
        portal: PortalControllerBlockEntity, depth: Int, source: RenderTarget, rect: IntArray, frame: Int, quad: () -> Matrix3d,
    ) {
        val it = remembered[portalKey(portal)] ?: return
        if (frame - it.wantedAt > KEEP_FRAMES || depth >= it.endDepth) return
        if (it.takenAt == frame && depth >= it.takenDepth) return
        if (depth < (it.endDepth * PortalRenderer.endImageDepth).roundToInt()) return

        val at = quad()
        if (depth < it.endDepth - 1 && !onScreen(at)) return
        imageLike(source, it.image)
        copy(source, it.image, rect)

        it.quad = at
        it.last = it.nextLast
        it.takenDepth = depth
        it.bounds = boundsOf(rect, source)
        it.takenAt = frame
    }

    fun fill(
        portal: PortalControllerBlockEntity, depth: Int, poly: List<Vector3f>, to: Matrix3d, target: RenderTarget, frame: Int,
        mask: PortalMaskProjection?,
    ): Boolean {
        val key = portalKey(portal)
        val it = remembered.remove(key) ?: run {
            while (remembered.size >= MAX_REMEMBERED) {
                val oldest = remembered.keys.first()
                remembered.remove(oldest)?.image?.destroyBuffers()
            }
            val image = imageLike(target, null)
            target.bindWrite(true)
            Remembered(image)
        }
        remembered[key] = it

        if (it.wantedAt != frame) it.nextEndDepth = 0
        it.wantedAt = frame
        it.nextEndDepth = max(it.nextEndDepth, depth)

        if (it.takenAt != frame) {
            it.endDepth = it.nextEndDepth
            if (depth == it.endDepth) it.nextLast = to
        }
        val quad = it.quad ?: return false
        val last = it.last ?: return false
        if (it.takenAt < 0 || frame - it.takenAt > 2) return false
        return draw(poly, to, quad, last, it.image, it.bounds, mask)
    }

    fun clear() {
        for (r in remembered.values) r.image.destroyBuffers()
        remembered.clear()
        scratch?.destroyBuffers()
        scratch = null
        if (depthImage != 0) GL11.glDeleteTextures(depthImage)
        depthImage = 0
        depthWidth = 0
        depthHeight = 0
    }
}
