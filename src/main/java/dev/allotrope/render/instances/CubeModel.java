package dev.allotrope.render.instances;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.allotrope.Modules;
import dev.allotrope.mixin.model_cache.BufferBuilderAccess;
import dev.allotrope.mixin.model_cache.ByteBufferBuilderAccess;
import dev.allotrope.mixin.model_cache.PoseAccess;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.ModelPart.Polygon;
import net.minecraft.client.model.geom.ModelPart.Vertex;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/** A render-thread-only traversal plan attached to the model, so reloads release plans with their roots. */
public final class CubeModel {
    public interface Holder {
        CubeModel allotrope$boxes();
    }

    public static boolean enabled = true;
    private static final int STRIDE = InstanceLimits.STRIDE;
    public static final boolean STATS = Boolean.getBoolean("allotrope.cube_instances.stats");
    public static long models, boxes, draws;
    public static final CubeModel UNSUPPORTED = new CubeModel(null, null, null, null, 0);

    static final int MAX_DEPTH = 16;
    private static final Matrix4f[] M4_STACK = new Matrix4f[MAX_DEPTH];
    private static final Matrix3f[] M3_STACK = new Matrix3f[MAX_DEPTH];
    private static final Quaternionf SCRATCH_QUAT = new Quaternionf();

    static {
        for (int i = 0; i < MAX_DEPTH; i++) {
            M4_STACK[i] = new Matrix4f();
            M3_STACK[i] = new Matrix3f();
        }
    }

    private final ModelPart part;
    private final Box[] geometry;
    private final CubeModel[] children;
    final ModelPart[] flatParts;
    private final int count;
    private static final boolean SODIUM = Modules.SODIUM;

    private CubeModel(ModelPart part, Box[] geometry, CubeModel[] children, ModelPart[] flatParts, int count) {
        this.part = part;
        this.geometry = geometry;
        this.children = children;
        this.flatParts = flatParts;
        this.count = count;
    }

    public static CubeModel bake(ModelPart part) {
        List<ModelPart> flat = new ArrayList<>();
        CubeModel root = bakeNode(part, flat);
        if (root == UNSUPPORTED) return UNSUPPORTED;
        return new CubeModel(root.part, root.geometry, root.children, flat.toArray(ModelPart[]::new), root.count);
    }

    private static CubeModel bakeNode(ModelPart part, List<ModelPart> flat) {
        flat.add(part);
        List<CubeModel> children = new ArrayList<>();
        int count = part.cubes.size();
        if (count > InstanceLimits.MAX_BOXES) return UNSUPPORTED;
        for (var child : part.children.values()) {
            CubeModel node = bakeNode(child, flat);
            if (node == UNSUPPORTED) return UNSUPPORTED;
            children.add(node);
            count += node.count;
            if (count > InstanceLimits.MAX_BOXES) return UNSUPPORTED;
        }
        Box[] boxes = new Box[part.cubes.size()];
        for (int i = 0; i < boxes.length; i++) {
            Box box = create(part.cubes.get(i).polygons);
            if (box == null) return UNSUPPORTED;
            boxes[i] = box;
        }
        return new CubeModel(part, boxes, children.toArray(CubeModel[]::new), null, count);
    }

    int maxBoxes() {
        return count;
    }

    int emit(BufferBuilderAccess builder, PoseStack stack, int tint, int overlay, int light) {
        if (count == 0) return 0;
        var buffer = builder.allotrope$buffer();
        var storage = (ByteBufferBuilderAccess) buffer;
        long start = storage.allotrope$writeOffset();
        if (start < 0 || storage.allotrope$pointer() == 0 || start > Integer.MAX_VALUE - count * STRIDE) {
            throw new IllegalStateException("Invalid instance staging offset");
        }
        long base = buffer.reserve(count * STRIDE);
        long limit = Math.addExact(base, count * STRIDE);
        if (base == 0 || base != storage.allotrope$pointer() + start || storage.allotrope$writeOffset() != start + count * STRIDE) {
            throw new IllegalStateException("Invalid instance reservation");
        }
        PoseStack.Pose root = stack.last();
        int n = emitToAddress(base, limit, root, tint, overlay, light, M4_STACK, M3_STACK, SCRATCH_QUAT);
        long end = base + (long) n * STRIDE;
        if (n != count) {
            storage.allotrope$setWriteOffset(start + (long) n * STRIDE);
            if (n == 0) return 0;
        }
        builder.allotrope$setVertices(builder.allotrope$vertices() + n);
        builder.allotrope$setVertexPointer(end - STRIDE);
        if (STATS) {
            models++;
            boxes += n;
        }
        return n;
    }

    int emitToAddress(long base, long limit, PoseStack.Pose root, int tint, int overlay, int light,
                      Matrix4f[] m4Stack, Matrix3f[] m3Stack, Quaternionf scratchQuat) {
        if (count == 0) return 0;
        m4Stack[0].set(root.pose());
        m3Stack[0].set(root.normal());
        boolean trusted = ((PoseAccess) (Object) root).allotrope$trustedNormals();
        long end = emitFast(base, limit, 0, trusted, ARGB.toABGR(tint), overlay & 0xffffffffL | (long) light << 32,
                m4Stack, m3Stack, scratchQuat);
        return (int) ((end - base) / STRIDE);
    }

    private long emitFast(long ptr, long limit, int depth, boolean trusted, int color, long lights,
                          Matrix4f[] m4Stack, Matrix3f[] m3Stack, Quaternionf scratchQuat) {
        if (!part.visible || count == 0) return ptr;

        float px = part.x, py = part.y, pz = part.z;
        float xr = part.xRot, yr = part.yRot, zr = part.zRot;
        float xs = part.xScale, ys = part.yScale, zs = part.zScale;

        // Fast path for unrotated, unscaled leaf parts: avoid copying Matrix4f + Matrix3f completely.
        if (children.length == 0 && xr == 0.0F && yr == 0.0F && zr == 0.0F
                && xs == 1.0F && ys == 1.0F && zs == 1.0F) {
            if (!part.skipDraw && geometry.length != 0) {
                if (limit - ptr < (long) geometry.length * STRIDE) throw new IllegalStateException("Instance range exceeded");
                Matrix4f pm4 = m4Stack[depth];
                Matrix3f pm3 = m3Stack[depth];
                int nx, ny, nz;
                if (trusted) {
                    nx = pack(pm3.m00, pm3.m01, pm3.m02);
                    ny = pack(pm3.m10, pm3.m11, pm3.m12);
                    nz = pack(pm3.m20, pm3.m21, pm3.m22);
                } else {
                    nx = packNormalized(pm3.m00, pm3.m01, pm3.m02);
                    ny = packNormalized(pm3.m10, pm3.m11, pm3.m12);
                    nz = packNormalized(pm3.m20, pm3.m21, pm3.m22);
                }
                if (px == 0.0F && py == 0.0F && pz == 0.0F) {
                    for (Box box : geometry) {
                        box.write(ptr, pm4, nx, ny, nz, color, lights);
                        ptr += STRIDE;
                    }
                } else {
                    float ox = px * (1.0F / 16.0F);
                    float oy = py * (1.0F / 16.0F);
                    float oz = pz * (1.0F / 16.0F);
                    for (Box box : geometry) {
                        box.writeOffset(ptr, pm4, ox, oy, oz, nx, ny, nz, color, lights);
                        ptr += STRIDE;
                    }
                }
            }
            return ptr;
        }

        int nextDepth = depth + 1;
        if (nextDepth >= MAX_DEPTH) {
            throw new IllegalStateException("ModelPart hierarchy exceeded max depth " + MAX_DEPTH);
        }
        Matrix4f m4 = m4Stack[nextDepth].set(m4Stack[depth]);
        Matrix3f m3 = m3Stack[nextDepth].set(m3Stack[depth]);
        boolean partTrusted = trusted;

        if (px != 0.0F || py != 0.0F || pz != 0.0F) {
            m4.translate(px * (1.0F / 16.0F), py * (1.0F / 16.0F), pz * (1.0F / 16.0F));
        }
        if (xr != 0.0F || yr != 0.0F || zr != 0.0F) {
            if (SODIUM) {
                rotatePairZYX(m4, m3, zr, yr, xr);
            } else {
                scratchQuat.rotationZYX(zr, yr, xr);
                m4.rotate(scratchQuat);
                m3.rotate(scratchQuat);
            }
        }
        if (xs != 1.0F || ys != 1.0F || zs != 1.0F) {
            m4.scale(xs, ys, zs);
            if (Math.abs(xs) == Math.abs(ys) && Math.abs(ys) == Math.abs(zs)) {
                if (xs < 0.0F || ys < 0.0F || zs < 0.0F) {
                    m3.scale(Math.signum(xs), Math.signum(ys), Math.signum(zs));
                }
            } else {
                float ix = 1.0F / xs, iy = 1.0F / ys, iz = 1.0F / zs;
                float i = Mth.fastInvCubeRoot(Math.abs(ix * iy * iz));
                m3.scale(i * ix, i * iy, i * iz);
                partTrusted = false;
            }
        }

        if (!part.skipDraw && geometry.length != 0) {
            if (limit - ptr < (long) geometry.length * STRIDE) throw new IllegalStateException("Instance range exceeded");
            int nx, ny, nz;
            if (partTrusted) {
                nx = pack(m3.m00, m3.m01, m3.m02);
                ny = pack(m3.m10, m3.m11, m3.m12);
                nz = pack(m3.m20, m3.m21, m3.m22);
            } else {
                nx = packNormalized(m3.m00, m3.m01, m3.m02);
                ny = packNormalized(m3.m10, m3.m11, m3.m12);
                nz = packNormalized(m3.m20, m3.m21, m3.m22);
            }
            for (Box box : geometry) {
                box.write(ptr, m4, nx, ny, nz, color, lights);
                ptr += STRIDE;
            }
        }
        for (CubeModel child : children) {
            ptr = child.emitFast(ptr, limit, nextDepth, partTrusted, color, lights, m4Stack, m3Stack, scratchQuat);
        }
        return ptr;
    }

    /** Single-trig ZYX rotation applied to both pose and normal matrices, with 1-axis fast paths. */
    private static void rotatePairZYX(Matrix4f m4, Matrix3f m3, float z, float y, float x) {
        if (z == 0.0F && y == 0.0F) {
            float s = (float) Math.sin(x), c = (float) Math.cos(x);
            rotX4(m4, c, s);
            rotX3(m3, c, s);
            return;
        }
        if (z == 0.0F && x == 0.0F) {
            float s = (float) Math.sin(y), c = (float) Math.cos(y);
            rotY4(m4, c, s);
            rotY3(m3, c, s);
            return;
        }
        if (y == 0.0F && x == 0.0F) {
            float s = (float) Math.sin(z), c = (float) Math.cos(z);
            rotZ4(m4, c, s);
            rotZ3(m3, c, s);
            return;
        }
        if (z != 0.0F) {
            float sz = (float) Math.sin(z), cz = (float) Math.cos(z);
            rotZ4(m4, cz, sz);
            rotZ3(m3, cz, sz);
        }
        if (y != 0.0F) {
            float sy = (float) Math.sin(y), cy = (float) Math.cos(y);
            rotY4(m4, cy, sy);
            rotY3(m3, cy, sy);
        }
        if (x != 0.0F) {
            float sx = (float) Math.sin(x), cx = (float) Math.cos(x);
            rotX4(m4, cx, sx);
            rotX3(m3, cx, sx);
        }
    }

    private static void rotX4(Matrix4f m, float c, float s) {
        float nm10 = m.m10() * c + m.m20() * s;
        float nm11 = m.m11() * c + m.m21() * s;
        float nm12 = m.m12() * c + m.m22() * s;
        float nm20 = m.m10() * -s + m.m20() * c;
        float nm21 = m.m11() * -s + m.m21() * c;
        float nm22 = m.m12() * -s + m.m22() * c;
        m.m10(nm10).m11(nm11).m12(nm12).m20(nm20).m21(nm21).m22(nm22);
    }

    private static void rotX3(Matrix3f m, float c, float s) {
        float nm10 = m.m10 * c + m.m20 * s;
        float nm11 = m.m11 * c + m.m21 * s;
        float nm12 = m.m12 * c + m.m22 * s;
        float nm20 = m.m10 * -s + m.m20 * c;
        float nm21 = m.m11 * -s + m.m21 * c;
        float nm22 = m.m12 * -s + m.m22 * c;
        m.m10 = nm10; m.m11 = nm11; m.m12 = nm12;
        m.m20 = nm20; m.m21 = nm21; m.m22 = nm22;
    }

    private static void rotY4(Matrix4f m, float c, float s) {
        float nm00 = m.m00() * c + m.m20() * -s;
        float nm01 = m.m01() * c + m.m21() * -s;
        float nm02 = m.m02() * c + m.m22() * -s;
        float nm20 = m.m00() * s + m.m20() * c;
        float nm21 = m.m01() * s + m.m21() * c;
        float nm22 = m.m02() * s + m.m22() * c;
        m.m00(nm00).m01(nm01).m02(nm02).m20(nm20).m21(nm21).m22(nm22);
    }

    private static void rotY3(Matrix3f m, float c, float s) {
        float nm00 = m.m00 * c + m.m20 * -s;
        float nm01 = m.m01 * c + m.m21 * -s;
        float nm02 = m.m02 * c + m.m22 * -s;
        float nm20 = m.m00 * s + m.m20 * c;
        float nm21 = m.m01 * s + m.m21 * c;
        float nm22 = m.m02 * s + m.m22 * c;
        m.m00 = nm00; m.m01 = nm01; m.m02 = nm02;
        m.m20 = nm20; m.m21 = nm21; m.m22 = nm22;
    }

    private static void rotZ4(Matrix4f m, float c, float s) {
        float nm00 = m.m00() * c + m.m10() * s;
        float nm01 = m.m01() * c + m.m11() * s;
        float nm02 = m.m02() * c + m.m12() * s;
        float nm10 = m.m00() * -s + m.m10() * c;
        float nm11 = m.m01() * -s + m.m11() * c;
        float nm12 = m.m02() * -s + m.m12() * c;
        m.m00(nm00).m01(nm01).m02(nm02).m10(nm10).m11(nm11).m12(nm12);
    }

    private static void rotZ3(Matrix3f m, float c, float s) {
        float nm00 = m.m00 * c + m.m10 * s;
        float nm01 = m.m01 * c + m.m11 * s;
        float nm02 = m.m02 * c + m.m12 * s;
        float nm10 = m.m00 * -s + m.m10 * c;
        float nm11 = m.m01 * -s + m.m11 * c;
        float nm12 = m.m02 * -s + m.m12 * c;
        m.m00 = nm00; m.m01 = nm01; m.m02 = nm02;
        m.m10 = nm10; m.m11 = nm11; m.m12 = nm12;
    }

    private static int pack(float x, float y, float z) {
        return component(x) | component(y) << 8 | component(z) << 16;
    }

    private static int packNormalized(float x, float y, float z) {
        float invLen = org.joml.Math.invsqrt(x * x + y * y + z * z);
        return pack(x * invLen, y * invLen, z * invLen);
    }

    private static int component(float v) {
        return (int) (Math.clamp(v, -1.0f, 1.0f) * 127.0f) & 255;
    }

    private static final int[] CORNERS = {5,4,0,1, 3,2,6,7, 0,4,6,2, 1,0,2,3, 5,1,3,7, 4,5,7,6};

    /** Validate every face at bake time, including mirrored UVs and zero-thickness planes. */
    private static Box create(Polygon[] faces) {
        if (faces.length != 6) return null;
        for (Polygon polygon : faces) if (polygon.vertices().length != 4) return null;
        boolean flip = faces[2].normal().x() == 1;
        int mask = flip ? 3 : 0;
        Vertex origin = faces[0].vertices()[2 ^ mask];
        Vertex opposite = faces[1].vertices()[3 ^ mask];
        float a = faces[2].vertices()[1 ^ mask].u(), b = faces[0].vertices()[1 ^ mask].u();
        float c = faces[0].vertices()[mask].u(), d = faces[1].vertices()[mask].u();
        float e = faces[4].vertices()[mask].u(), f = faces[5].vertices()[mask].u();
        float g = faces[0].vertices()[mask].v(), h = faces[0].vertices()[2 ^ mask].v(), i = faces[2].vertices()[2 ^ mask].v();
        float[] lo = {b,c,a,b,c,e}, hi = {c,d,b,c,e,f};
        int[] axes = {-2, 2, flip ? 1 : -1, -3, flip ? -1 : 1, 3};
        for (int face = 0; face < 6; face++) {
            var normal = faces[face].normal();
            int axis = axes[face];
            for (int n = 0; n < 3; n++) {
                if (normal.get(n) != (Math.abs(axis) == n + 1 ? Integer.signum(axis) : 0)) return null;
            }
            for (int s = 0; s < 4; s++) {
                int corner = CORNERS[face * 4 + s];
                Vertex v = faces[face].vertices()[s ^ mask];
                if (v.x() != ((corner & 1) == 0 ? origin.x() : opposite.x())
                        || v.y() != ((corner & 2) == 0 ? origin.y() : opposite.y())
                        || v.z() != ((corner & 4) == 0 ? origin.z() : opposite.z())
                        || v.u() != (s == 0 || s == 3 ? hi[face] : lo[face])
                        || v.v() != (s < 2 ? (face == 0 ? g : h) : (face == 0 ? h : face == 1 ? g : i))) return null;
            }
        }
        return new Box(origin.worldX(), origin.worldY(), origin.worldZ(),
                opposite.worldX(), opposite.worldY(), opposite.worldZ(), a, b, c, d, e, f, g, h, i, flip);
    }
}
