// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.mixin.client.VanillaPartAccess;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.SpriteCoordinateExpander;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraftforge.fml.ModList;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import yesman.epicfight.api.client.model.Mesh;
import yesman.epicfight.api.client.model.MeshPart;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.client.model.StaticMesh;
import yesman.epicfight.api.client.model.VertexBuilder;
import yesman.epicfight.api.client.model.rebake.RebakedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.main.EpicFightSharedConstants;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.Arrays;

public final class CpuSkinning {
    private static final ThreadLocal<CpuSkinning> SCRATCH = ThreadLocal.withInitial(CpuSkinning::new);

    static {
        ClientLifecycle.onDisconnectOrUnload(CpuSkinning::clearRetainedGeometry);
    }
    private static final int CACHE_SIZE = 1024;
    private static final boolean REUSE_POSITIONS = AwakeConfig.INSTANCE.indexedPositions;
    private static final boolean INDEX_TRANSLUCENT = AwakeConfig.INSTANCE.indexedTranslucentGeometry;
    private static final boolean COMPILE_TOPOLOGY = AwakeConfig.INSTANCE.compiledSkinning;
    private static final boolean CACHE_ATLAS_UVS = AwakeConfig.INSTANCE.cacheAtlasUvs;
    private static final boolean BATCHED_SKINNING = AwakeConfig.INSTANCE.batchedSkinning;
    private final int[] epochs = new int[CACHE_SIZE];
    private final int[] positionIds = new int[CACHE_SIZE];
    private final int[] normalIds = new int[CACHE_SIZE];
    private final float[] vertices = new float[CACHE_SIZE * 6];
    private final int[] packedNormals = new int[CACHE_SIZE];
    private final int[] positionEpochs = new int[CACHE_SIZE];
    private final int[] positionKeys = new int[CACHE_SIZE];
    private final float[] transformedPositions = new float[CACHE_SIZE * 3];
    private final BulkVertices bulk = new BulkVertices();
    private final Vector4f position = new Vector4f();
    private final Vector3f normal = new Vector3f();
    private OpenMatrix4f[] model = {};
    private OpenMatrix4f[] local = {};
    private int[] modelEpochs = {};
    private int[] localEpochs = {};
    private int epoch;
    private int drawEpoch;
    private Armature armature;
    private OpenMatrix4f[] poses;
    private OpenMatrix4f partTransform;
    private boolean inUse;
    private boolean reportedPacked;
    private RetainedGeometry retained;
    private ArmorPass armorPass;
    private ArmorPass viewOwner;
    private SpriteUvCache atlasUvs;
    private SkinnedMesh scopedMesh;
    private Armature scopedArmature;
    private OpenMatrix4f[] scopedPoses;
    private int scopedEntity;

    private CpuSkinning() {}

    public static void clearRetainedGeometry() {
        CpuSkinning scratch = SCRATCH.get();
        scratch.retained = null;
        scratch.armorPass = null;
        scratch.viewOwner = null;
        scratch.atlasUvs = null;
        scratch.reportedPacked = false;
    }

    static RetainedGeometry.Layout staticLayout(SkinnedMesh mesh) {
        return supportsAccessors(mesh) ? SCRATCH.get().layouts().layout(mesh) : null;
    }

    static void forgetLayout(SkinnedMesh mesh) {
        var cache = SCRATCH.get().retained;
        if (cache != null) cache.forget(mesh);
    }

    public static void setArmorPassMesh(SkinnedMesh mesh) {
        CpuSkinning scratch = SCRATCH.get();
        if (scratch.armorPass == null && mesh != null && StaticParts.SUPPORTED) {
            scratch.armorPass = new ArmorPass(scratch.layouts());
        }
        if (scratch.armorPass != null) scratch.armorPass.begin(mesh);
    }

    private RetainedGeometry layouts() {
        if (retained == null) retained = new RetainedGeometry(part -> part instanceof VanillaPartAccess access
                && RetainedGeometry.isStaticTrace(access.awake$vanillaPartTracer()));
        return retained;
    }

    public static void drawRetainedBody(SkinnedMesh mesh, PoseStack stack, MultiBufferSource buffers, RenderType type,
                                        int light, float r, float g, float b, float a, int overlay,
                                        Armature armature, OpenMatrix4f[] poses, int entityId) {
        CpuSkinning scratch = SCRATCH.get();
        if (scratch.scopedMesh != null || scratch.inUse || !StaticParts.SUPPORTED) {
            if (RenderStats.ENABLED) RenderStats.retainedBodyBypass();
            mesh.draw(stack, buffers, type, light, r, g, b, a, overlay, armature, poses);
            return;
        }
        scratch.layouts();
        scratch.scopedMesh = mesh;
        scratch.scopedArmature = armature;
        scratch.scopedPoses = poses;
        scratch.scopedEntity = entityId;
        try {
            mesh.draw(stack, buffers, type, light, r, g, b, a, overlay, armature, poses);
        } finally {
            scratch.scopedMesh = null;
            scratch.scopedArmature = null;
            scratch.scopedPoses = null;
        }
    }

    public static boolean draw(SkinnedMesh mesh, PoseStack stack, VertexConsumer consumer, Mesh.DrawingFunction draw,
                               int light, float r, float g, float b, float a, int overlay,
                               Armature armature, OpenMatrix4f[] poses) {
        // Even drawParts reads raw arrays. Leave drawPosed uncancelled for modified accessors.
        if (!supportsAccessors(mesh)) return false;
        CpuSkinning scratch = SCRATCH.get();
        RetainedGeometry cache = scratch.scopedMesh == mesh && scratch.scopedArmature == armature
                && scratch.scopedPoses == poses ? scratch.retained : null;
        RetainedGeometry compiled = COMPILE_TOPOLOGY && armature != null && draw == Mesh.DrawingFunction.NEW_ENTITY
                ? scratch.layouts() : null;
        return scratch.render(mesh, stack, consumer, draw, light, r, g, b, a, overlay,
                armature, poses, cache, scratch.scopedEntity, scratch.armorPass, compiled);
    }

    static boolean draw(SkinnedMesh mesh, PoseStack stack, VertexConsumer consumer, Mesh.DrawingFunction draw,
                        int light, float r, float g, float b, float a, int overlay,
                        Armature armature, OpenMatrix4f[] poses, RetainedGeometry cache, int entityId) {
        return SCRATCH.get().render(mesh, stack, consumer, draw, light, r, g, b, a, overlay, armature, poses, cache, entityId, null, null);
    }

    static boolean drawArmor(SkinnedMesh mesh, PoseStack stack, VertexConsumer consumer, Mesh.DrawingFunction draw,
                             int light, float r, float g, float b, float a, int overlay,
                             Armature armature, OpenMatrix4f[] poses, ArmorPass pass) {
        return SCRATCH.get().render(mesh, stack, consumer, draw, light, r, g, b, a, overlay, armature, poses, null, 0, pass, null);
    }

    static boolean drawCompiled(SkinnedMesh mesh, PoseStack stack, VertexConsumer consumer, Mesh.DrawingFunction draw,
                                int light, float r, float g, float b, float a, int overlay,
                                Armature armature, OpenMatrix4f[] poses, RetainedGeometry layouts) {
        return SCRATCH.get().render(mesh, stack, consumer, draw, light, r, g, b, a, overlay, armature, poses, null, 0, null, layouts);
    }

    private boolean render(SkinnedMesh mesh, PoseStack stack, VertexConsumer consumer, Mesh.DrawingFunction draw,
                           int light, float r, float g, float b, float a, int overlay,
                           Armature armature, OpenMatrix4f[] poses, RetainedGeometry cache, int entityId,
                           ArmorPass pass, RetainedGeometry compiled) {
        if (poses.length > EpicFightSharedConstants.MAX_JOINTS || mesh.getMaxJointCount() >= poses.length) return false;
        if (inUse) return false;

        inUse = true;
        long start = RenderStats.start();
        try {
            float[] uv = mesh.uvs();
            if (CACHE_ATLAS_UVS && draw == Mesh.DrawingFunction.NEW_ENTITY && consumer != null
                    && consumer.getClass() == SpriteCoordinateExpander.class && AtlasSupport.SUPPORTED) {
                if (atlasUvs == null) atlasUvs = new SpriteUvCache();
                VertexConsumer delegate = atlasUvs.unwrap(consumer, uv);
                if (delegate != null) {
                    consumer = delegate;
                    uv = atlasUvs.mapped;
                }
            }
            if (pass != null && pass.mesh == mesh
                    && drawArmorPass(pass, mesh, stack, consumer, draw, uv, light, r, g, b, a, overlay, armature, poses)) return true;
            viewOwner = null;
            if (cache != null && drawCached(cache, entityId, mesh, stack, consumer, draw, light, r, g, b, a, overlay,
                    armature, poses, uv)) return true;
            if (cache != null && RenderStats.ENABLED) RenderStats.retainedBodyBypass();
            RetainedGeometry.Layout layout = compiled == null ? null : compiled.layout(mesh);
            if (layout != null) {
                if (!INDEX_TRANSLUCENT || draw != Mesh.DrawingFunction.NEW_ENTITY
                        || !drawIndexedTranslucent(mesh, layout, stack, consumer, uv, light, r, g, b, a, overlay, armature, poses)) {
                    BufferBuilder builder = bulkBuffer(consumer, draw);
                    if (builder != null && BATCHED_SKINNING) layout = compiled.packedLayout(mesh, layout);
                    SkinKernel kernel = builder != null && BATCHED_SKINNING ? layout.kernel() : null;
                    if (kernel != null) {
                        deformPacked(layout, kernel, armature, poses, stack.last().pose(), stack.last().normal());
                        emitBulk(layout, kernel, builder, uv, light, r, g, b, a, overlay);
                    } else {
                        deformView(mesh, layout, armature, poses, stack.last().pose(), stack.last().normal());
                        emit(layout, consumer, draw, uv, light, r, g, b, a, overlay);
                    }
                }
                if (RenderStats.ENABLED) RenderStats.compiledSkinning();
            } else {
                drawParts(mesh, stack, consumer, draw, light, r, g, b, a, overlay, armature, poses, uv);
            }
            return true;
        } catch (Throwable failure) {
            if (pass != null) pass.begin(null);
            viewOwner = null;
            throw failure;
        } finally {
            this.armature = null;
            this.poses = null;
            partTransform = null;
            inUse = false;
            if (RenderStats.ENABLED) RenderStats.skinDraw(start);
        }
    }

    private boolean drawCached(RetainedGeometry cache, int entityId, SkinnedMesh mesh, PoseStack stack,
                               VertexConsumer consumer, Mesh.DrawingFunction draw, int light, float r, float g,
                               float b, float a, int overlay, Armature armature, OpenMatrix4f[] poses, float[] uv) {
        RetainedGeometry.Layout layout = armature == null ? null : cache.layout(mesh);
        if (layout == null || layout.samples.length > CACHE_SIZE) return false;
        BufferBuilder builder = BATCHED_SKINNING ? bulkBuffer(consumer, draw) : null;
        if (builder != null) layout = cache.packedLayout(mesh, layout);
        RetainedGeometry.Entry entry = cache.entry(entityId);
        SkinKernel kernel = BATCHED_SKINNING ? layout.kernel() : null;
        boolean hit = entry.matches(layout, armature, poses);
        if (!hit) {
            if (RenderStats.ENABLED && entry.hasOtherOwner(armature)) RenderStats.retainedBodyConflict();
            if (!entry.capture(layout, armature, poses)) return false;
            int floats = kernel == null ? layout.samples.length * 6 : kernel.retainedFloats();
            if (entry.model.length < floats) entry.model = new float[floats];
            prepare(armature, poses);
            if (kernel != null) {
                for (int joint : layout.usedJointIds()) matrix(joint);
                kernel.capture(model, entry.model);
            } else {
                for (int i = 0; i < layout.samples.length; i++) {
                    int positionSource = REUSE_POSITIONS ? layout.positionSources[i] : i;
                    int source = layout.normalSources[i];
                    deform(mesh, layout.samples[i], positionSource != i, source != i);
                    if (positionSource != i) loadPosition(entry.model, positionSource * 6);
                    if (source != i) loadNormal(entry.model, source * 6);
                    store(entry.model, i * 6);
                }
            }
            entry.ready(layout);
        }
        Matrix4f pose = stack.last().pose();
        Matrix3f normalMatrix = stack.last().normal();
        if (kernel == null) builder = null;
        if (kernel != null) {
            kernel.renderRetained(entry.model, pose, normalMatrix, builder == null ? vertices : null);
        } else {
            for (int i = 0; i < layout.samples.length; i++) {
                int offset = i * 6;
                int positionSource = REUSE_POSITIONS ? layout.positionSources[i] : i;
                if (positionSource == i) {
                    loadPosition(entry.model, offset);
                    position.mul(pose);
                } else {
                    loadPosition(vertices, positionSource * 6);
                }
                int source = layout.normalSources[i];
                if (source == i) {
                    loadNormal(entry.model, offset);
                    normal.mul(normalMatrix);
                } else {
                    loadNormal(vertices, source * 6);
                }
                store(vertices, offset);
            }
        }
        if (builder != null) emitBulk(layout, kernel, builder, uv, light, r, g, b, a, overlay);
        else emit(layout, consumer, draw, uv, light, r, g, b, a, overlay);
        if (RenderStats.ENABLED) {
            RenderStats.layoutReuse(REUSE_POSITIONS ? layout.sharedPositions : 0, layout.sharedNormals);
            RenderStats.retainedBody(hit);
        }
        return true;
    }

    private boolean drawArmorPass(ArmorPass pass, SkinnedMesh mesh, PoseStack stack, VertexConsumer consumer,
                                  Mesh.DrawingFunction draw, float[] uv, int light, float r, float g, float b, float a,
                                  int overlay, Armature armature, OpenMatrix4f[] poses) {
        RetainedGeometry.Layout layout = armature == null ? null : pass.layouts.layout(mesh);
        if (layout == null) {
            if (RenderStats.ENABLED) RenderStats.armorPassBypass();
            return false;
        }
        BufferBuilder builder = BATCHED_SKINNING ? bulkBuffer(consumer, draw) : null;
        if (builder != null) layout = pass.layouts.packedLayout(mesh, layout);
        SkinKernel direct = builder == null ? null : layout.kernel();
        Matrix4f pose = stack.last().pose();
        Matrix3f normals = stack.last().normal();
        // A wrapper change can require scattered vertices even on the same pose.
        boolean hit = viewOwner == pass && pass.direct == direct && pass.matchesOwner(armature)
                && pass.view.equals(pose) && pass.normal.equals(normals)
                && pass.entry.matchesPose(layout, armature, poses);
        if (!hit) {
            if (!pass.entry.capturePose(layout, armature, poses)) {
                if (RenderStats.ENABLED) RenderStats.armorPassBypass();
                return false;
            }
            if (direct != null) deformPacked(layout, direct, armature, poses, pose, normals);
            else deformView(mesh, layout, armature, poses, pose, normals);
            pass.view.set(pose);
            pass.normal.set(normals);
            pass.entry.ready(layout);
            pass.setOwner(armature);
            pass.direct = direct;
            pass.packed = false;
            viewOwner = pass;
        }
        if (direct != null) emitBulk(layout, direct, builder, uv, light, r, g, b, a, overlay);
        else emit(layout, consumer, draw, uv, light, r, g, b, a, overlay);
        if (RenderStats.ENABLED) RenderStats.armorPass(hit);
        return true;
    }

    private void deformPacked(RetainedGeometry.Layout layout, SkinKernel kernel, Armature owner,
                              OpenMatrix4f[] matrices, Matrix4f pose, Matrix3f normals) {
        prepare(owner, matrices);
        for (int joint : layout.usedJointIds()) matrix(joint);
        boolean hit = kernel.deformPacked(model, pose, normals);
        if (RenderStats.ENABLED) {
            if (hit) RenderStats.geometryHits++;
            RenderStats.layoutReuse(REUSE_POSITIONS ? layout.sharedPositions : 0, layout.sharedNormals);
        }
    }

    private void deformView(SkinnedMesh mesh, RetainedGeometry.Layout layout, Armature owner, OpenMatrix4f[] matrices,
                            Matrix4f pose, Matrix3f normals) {
        deformView(mesh, layout, owner, matrices, pose, normals, null, layout.samples.length);
    }

    private void deformView(SkinnedMesh mesh, RetainedGeometry.Layout layout, Armature owner, OpenMatrix4f[] matrices,
                            Matrix4f pose, Matrix3f normals, int[] active, int count) {
        prepare(owner, matrices);
        SkinKernel kernel = BATCHED_SKINNING ? layout.kernel() : null;
        if (kernel != null) {
            for (int joint : layout.usedJointIds()) matrix(joint);
            boolean hit = kernel.deform(model, pose, normals, vertices, active, count);
            if (RenderStats.ENABLED && hit) RenderStats.geometryHits++;
            if (RenderStats.ENABLED && active == null) {
                RenderStats.layoutReuse(REUSE_POSITIONS ? layout.sharedPositions : 0, layout.sharedNormals);
            }
            return;
        }
        for (int sample = 0; sample < count; sample++) {
            int i = active == null ? sample : active[sample];
            int positionSource = REUSE_POSITIONS ? layout.positionSources[i] : i;
            int source = layout.normalSources[i];
            deform(mesh, layout.samples[i], positionSource != i, source != i);
            if (positionSource == i) position.mul(pose);
            else loadPosition(vertices, positionSource * 6);
            if (source == i) normal.mul(normals);
            else loadNormal(vertices, source * 6);
            store(vertices, i * 6);
        }
        if (RenderStats.ENABLED && active == null) {
            RenderStats.layoutReuse(REUSE_POSITIONS ? layout.sharedPositions : 0, layout.sharedNormals);
        }
    }

    private boolean drawIndexedTranslucent(SkinnedMesh mesh, RetainedGeometry.Layout layout, PoseStack stack,
                                          VertexConsumer consumer, float[] uv, int light, float r, float g, float b,
                                          float a, int overlay, Armature armature, OpenMatrix4f[] poses) {
        BufferBuilder builder = TranslucentBatch.builder(consumer);
        if (!(builder instanceof TranslucentBatch.Buffer indexed) || !indexed.awake$canIndexGeometry(0)
                || !BulkVertices.enabled() || !BulkVertices.accepts(builder)) return false;
        TranslucentGeometry geometry = layout.translucent();
        if (geometry == null) return false;
        geometry.selectVisibleParts();
        if (geometry.cornerCount == 0) return true;
        if (geometry.vertexCount >= geometry.cornerCount || !indexed.awake$canIndexGeometry(geometry.cornerCount)) return false;

        deformView(mesh, layout, armature, poses, stack.last().pose(), stack.last().normal(),
                geometry.visibleSamples, geometry.sampleCount);
        for (int i = 0; i < geometry.sampleCount; i++) {
            int sample = geometry.visibleSamples[i];
            int source = layout.normalSources[sample];
            packedNormals[sample] = source == sample ? BulkVertices.packNormal(vertices, sample * 6) : packedNormals[source];
        }
        int[] depths = geometry.depths(vertices);
        ByteBuffer out = bulk.begin(geometry.vertexCount);
        int color = BulkVertices.color(r, g, b, a);
        int bytes = BulkVertices.pack(out, 0, geometry.sampleIds, geometry.uvOffsets, geometry.vertexCount,
                vertices, packedNormals, uv, color, light, overlay);
        BulkVertices.submit(builder, out, bytes);
        indexed.awake$appendIndexedGeometry(geometry.vertexCount, geometry.corners, geometry.cornerCount, depths);
        if (RenderStats.ENABLED) {
            RenderStats.indexedGeometry(geometry.vertexCount, geometry.cornerCount, geometry.edgeCount,
                    geometry.sampleCount, layout.samples.length);
        }
        return true;
    }

    private static BufferBuilder bulkBuffer(VertexConsumer consumer, Mesh.DrawingFunction draw) {
        if (draw != Mesh.DrawingFunction.NEW_ENTITY || consumer == null || !BulkVertices.enabled()) return null;
        BufferBuilder builder = TranslucentBatch.builder(consumer);
        return builder != null && BulkVertices.accepts(builder) ? builder : null;
    }

    private void emit(RetainedGeometry.Layout layout, VertexConsumer consumer, Mesh.DrawingFunction draw, float[] uv,
                      int light, float r, float g, float b, float a, int overlay) {
        BufferBuilder builder = bulkBuffer(consumer, draw);
        if (builder != null) {
            if (viewOwner == null || !viewOwner.packed) {
                for (int i = 0; i < layout.normalSources.length; i++) {
                    int source = layout.normalSources[i];
                    packedNormals[i] = source == i ? BulkVertices.packNormal(vertices, i * 6) : packedNormals[source];
                }
                if (viewOwner != null) viewOwner.packed = true;
            }
            emitBulk(layout, null, builder, uv, light, r, g, b, a, overlay);
            return;
        }
        if (RenderStats.ENABLED && draw == Mesh.DrawingFunction.NEW_ENTITY && consumer != null) {
            if (!BulkVertices.enabled()) RenderStats.bulkUnavailable++;
            else if (TranslucentBatch.builder(consumer) == null) RenderStats.bulkConsumer++;
            else RenderStats.bulkFormat++;
            RenderStats.bulkFallback();
        }
        for (RetainedGeometry.Part part : layout.parts) {
            if (part.part().isHidden()) continue;
            for (int i = 0; i < part.vertices().length; i++) {
                int index = part.sampleIds()[i] * 6;
                int texture = part.vertices()[i].uv * 2;
                draw.draw(consumer, vertices[index], vertices[index + 1], vertices[index + 2],
                        vertices[index + 3], vertices[index + 4], vertices[index + 5],
                        light, r, g, b, a, uv[texture], uv[texture + 1], overlay);
            }
        }
    }

    private void emitBulk(RetainedGeometry.Layout layout, SkinKernel kernel, BufferBuilder builder, float[] uv, int light,
                          float r, float g, float b, float a, int overlay) {
        int corners = 0;
        for (RetainedGeometry.Part part : layout.parts) {
            if (!part.part().isHidden()) corners += part.sampleIds().length;
        }
        if (corners == 0) return;
        ByteBuffer out = bulk.begin(corners);
        int color = BulkVertices.color(r, g, b, a);
        int end = 0;
        for (int p = 0; p < layout.parts.length; p++) {
            RetainedGeometry.Part part = layout.parts[p];
            if (part.part().isHidden()) continue;
            end = kernel == null
                    ? BulkVertices.pack(out, end, part.sampleIds(), part.uvOffsets(), vertices, packedNormals, uv, color, light, overlay)
                    : kernel.packPart(out, end, p, part.uvOffsets(), uv, color, light, overlay);
        }
        BulkVertices.submit(builder, out, end);
        if (kernel != null && !reportedPacked) {
            reportedPacked = true;
            AwakeConfig.LOGGER.info("Submitted compiled CPU vertices directly from transformed positions and normals");
        }
        if (RenderStats.ENABLED) RenderStats.bulkSubmit(corners);
    }

    static final class ArmorPass {
        private final RetainedGeometry layouts;
        private final RetainedGeometry.Entry entry = new RetainedGeometry.Entry();
        private final Matrix4f view = new Matrix4f();
        private final Matrix3f normal = new Matrix3f();
        private SkinnedMesh mesh;
        private WeakReference<Armature> owner;
        private SkinKernel direct;
        private boolean packed;

        ArmorPass(RetainedGeometry layouts) { this.layouts = layouts; }

        void begin(SkinnedMesh mesh) {
            this.mesh = mesh;
            owner = null;
            direct = null;
            entry.invalidate();
        }

        boolean matchesOwner(Armature armature) {
            return owner != null && owner.get() == armature;
        }

        void setOwner(Armature armature) {
            if (owner == null || owner.get() != armature) {
                owner = armature == null ? null : new WeakReference<>(armature);
            }
        }

        SkinnedMesh currentMesh() { return mesh; }
    }

    public static boolean supportsAccessors(SkinnedMesh mesh) {
        if (!StaticParts.SUPPORTED) return false;
        Class<?> type = mesh.getClass();
        if (type == RebakedMesh.class) return StaticParts.REBAKED;
        return type == SkinnedMesh.class || INHERITED.get(type);
    }

    private static final ClassValue<Boolean> INHERITED = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("getVertexPosition", int.class, Vector4f.class, OpenMatrix4f[].class)
                        .getDeclaringClass() == SkinnedMesh.class
                        && type.getMethod("getVertexNormal", int.class, int.class, Vector3f.class, OpenMatrix4f[].class)
                        .getDeclaringClass() == SkinnedMesh.class;
            } catch (ReflectiveOperationException | SecurityException | LinkageError unavailable) {
                return false;
            }
        }
    };

    private static final class StaticParts {
        private static final boolean SUPPORTED = StockRenderTypes.stockHooks(StaticMesh.class)
                && StockRenderTypes.stockHooks(SkinnedMesh.class)
                && StockRenderTypes.stockHooks(MeshPart.class)
                && StockRenderTypes.stockHooks(SkinnedMesh.SkinnedMeshPart.class)
                && StockRenderTypes.stockHooks(VertexBuilder.class);
        private static final boolean REBAKED = StockRenderTypes.stockHooks(RebakedMesh.class);
    }

    private static final class AtlasSupport {
        private static final boolean SUPPORTED = verify();

        private static boolean verify() {
            var wrappers = StockRenderTypes.foreignHooks(SpriteCoordinateExpander.class);
            var sprites = StockRenderTypes.foreignHooks(TextureAtlasSprite.class);
            boolean supported = SpriteUvCache.supports(wrappers, sprites,
                    (id, version) -> TranslucentBatch.version(ModList.get(), id, version));
            AwakeConfig.LOGGER.info("Atlas UV cache eligible={}, wrapper={}, sprite={}", supported, wrappers, sprites);
            return supported;
        }
    }

    // Uses the draw order and pose composition of Epic Fight 20.15.5's SkinnedMesh.drawPosed.
    private void drawParts(SkinnedMesh mesh, PoseStack stack, VertexConsumer consumer, Mesh.DrawingFunction draw,
                           int light, float r, float g, float b, float a, int overlay,
                           Armature armature, OpenMatrix4f[] poses, float[] uv) {
        Matrix4f pose = stack.last().pose();
        Matrix3f normalMatrix = stack.last().normal();
        prepare(armature, poses);
        for (SkinnedMesh.SkinnedMeshPart part : mesh.getAllParts()) {
            if (part.isHidden()) continue;
            OpenMatrix4f transform = part.getVanillaPartTransform();
            if (transform != null || partTransform != null) advancePart();
            partTransform = transform;
            for (VertexBuilder vertex : part.getVertices()) {
                skin(mesh, vertex, pose, normalMatrix);
                draw.draw(consumer, position.x, position.y, position.z, normal.x, normal.y, normal.z,
                        light, r, g, b, a, uv[vertex.uv * 2], uv[vertex.uv * 2 + 1], overlay);
            }
        }
    }

    private void prepare(Armature armature, OpenMatrix4f[] poses) {
        this.armature = armature;
        this.poses = poses;
        if (model.length < poses.length) {
            model = OpenMatrix4f.allocateMatrixArray(poses.length);
            local = OpenMatrix4f.allocateMatrixArray(poses.length);
            modelEpochs = new int[poses.length];
            localEpochs = new int[poses.length];
        }
        if (++drawEpoch == 0) {
            Arrays.fill(modelEpochs, 0);
            drawEpoch = 1;
        }
        advancePart();
    }

    private void advancePart() {
        if (++epoch == 0) {
            Arrays.fill(epochs, 0);
            Arrays.fill(positionEpochs, 0);
            Arrays.fill(localEpochs, 0);
            epoch = 1;
        }
    }

    private OpenMatrix4f matrix(int i) {
        if (modelEpochs[i] != drawEpoch) {
            model[i].load(poses[i]);
            if (armature != null) model[i].mulBack(armature.searchJointById(i).getToOrigin());
            modelEpochs[i] = drawEpoch;
            if (RenderStats.ENABLED) RenderStats.paletteJoint();
        }
        if (partTransform == null) return model[i];
        if (localEpochs[i] != epoch) {
            local[i].load(model[i]).mulBack(partTransform);
            localEpochs[i] = epoch;
        }
        return local[i];
    }

    private void skin(SkinnedMesh mesh, VertexBuilder vertex, Matrix4f pose, Matrix3f normalMatrix) {
        int slot = (vertex.position * 0x9E3779B9 + vertex.normal * 0x85EBCA6B) >>> 22;
        int i = slot * 6;
        if (epochs[slot] == epoch && positionIds[slot] == vertex.position && normalIds[slot] == vertex.normal) {
            position.set(vertices[i], vertices[i + 1], vertices[i + 2], 1.0F);
            normal.set(vertices[i + 3], vertices[i + 4], vertices[i + 5]);
            if (RenderStats.ENABLED) RenderStats.skinVertex(true);
            return;
        }
        int posSlot = vertex.position & (CACHE_SIZE - 1);
        int p = posSlot * 3;
        boolean sharedPosition = REUSE_POSITIONS && positionEpochs[posSlot] == epoch && positionKeys[posSlot] == vertex.position;
        deform(mesh, vertex, sharedPosition, false);
        if (sharedPosition) {
            position.set(transformedPositions[p], transformedPositions[p + 1], transformedPositions[p + 2], 1.0F);
            if (RenderStats.ENABLED) RenderStats.positionReuse();
        } else {
            position.mul(pose);
            if (REUSE_POSITIONS) {
                positionKeys[posSlot] = vertex.position;
                positionEpochs[posSlot] = epoch;
                transformedPositions[p] = position.x;
                transformedPositions[p + 1] = position.y;
                transformedPositions[p + 2] = position.z;
            }
        }
        normal.mul(normalMatrix);
        if (RenderStats.ENABLED) RenderStats.skinVertex(false);
        positionIds[slot] = vertex.position;
        normalIds[slot] = vertex.normal;
        epochs[slot] = epoch;
        store(vertices, i);
    }

    private void loadNormal(float[] values, int offset) {
        normal.set(values[offset + 3], values[offset + 4], values[offset + 5]);
    }

    private void loadPosition(float[] values, int offset) {
        position.set(values[offset], values[offset + 1], values[offset + 2], 1.0F);
    }

    private void store(float[] values, int index) {
        values[index] = position.x;
        values[index + 1] = position.y;
        values[index + 2] = position.z;
        values[index + 3] = normal.x;
        values[index + 4] = normal.y;
        values[index + 5] = normal.z;
    }

    private void deform(SkinnedMesh mesh, VertexBuilder vertex, boolean sharedPosition, boolean sharedNormal) {
        if (sharedPosition && sharedNormal) return;
        int p = vertex.position * 3;
        int n = vertex.normal * 3;
        float[] positions = mesh.positions();
        float[] normals = mesh.normals();
        float x = positions[p], y = positions[p + 1], z = positions[p + 2];
        float nx = normals[n], ny = normals[n + 1], nz = normals[n + 2];
        int influences = mesh.affectingJointCounts()[vertex.position];
        int[] jointIds = mesh.affectingJointIndices()[vertex.position];
        int[] weightIds = mesh.affectingWeightIndices()[vertex.position];
        float[] weights = mesh.weights();
        float px = 0, py = 0, pz = 0;
        float ox = 0, oy = 0, oz = 0;
        for (int i = 0; i < influences; i++) {
            OpenMatrix4f m = matrix(jointIds[i]);
            float weight = weights[weightIds[i]];
            if (!sharedPosition) {
                px = (m.m00 * x + m.m10 * y + m.m20 * z + m.m30) * weight + px;
                py = (m.m01 * x + m.m11 * y + m.m21 * z + m.m31) * weight + py;
                pz = (m.m02 * x + m.m12 * y + m.m22 * z + m.m32) * weight + pz;
            }
            if (!sharedNormal) {
                ox = (m.m00 * nx + m.m10 * ny + m.m20 * nz + 0.0F) * weight + ox;
                oy = (m.m01 * nx + m.m11 * ny + m.m21 * nz + 0.0F) * weight + oy;
                oz = (m.m02 * nx + m.m12 * ny + m.m22 * nz + 0.0F) * weight + oz;
            }
        }
        position.set(px, py, pz, 1.0F);
        normal.set(ox, oy, oz);
    }
}
