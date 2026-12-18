// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.awake.epicfight.AwakeConfig;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraftforge.fml.ModList;
import org.lwjgl.opengl.GL;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

import static org.lwjgl.opengl.GL44C.*;

/** Shares upload storage, never render state or draw order. Only immediate world buffers reach this path. */
public final class StreamDraw extends VertexBuffer {
    private static final String IF_BUFFER_RENDERER =
            "net.raphimc.immediatelyfast.injection.mixins.hud_batching.compat.MixinBufferRenderer";
    private static final String IF_VERTEX_BUFFER =
            "net.raphimc.immediatelyfast.injection.mixins.fast_buffer_upload.MixinVertexBuffer";
    private static final String OCULUS_VERTEX_BUFFER = "net.irisshaders.iris.mixin.MixinVertexBuffer";
    private static final String EMBEDDIUM_VERTEX_BUFFER =
            "me.jellysquid.mods.sodium.mixin.features.render.immediate.buffer_builder.VertexBufferMixin";

    private static MappedStream stream;
    private static StreamDraw entity, text;
    private static boolean modeChecked, oculusMode, disabled;
    private static int busyFrame = -1;
    private BufferBuilder.DrawState state;
    private long indexOffset;

    static {
        ClientLifecycle.onDisconnectOrUnload(StreamDraw::reset);
    }

    StreamDraw(VertexFormat format) {
        super(Usage.STATIC);
        bind();
        var elements = format.getElements();
        for (int i = 0; i < elements.size(); i++) {
            var e = elements.get(i);
            if (e == DefaultVertexFormat.ELEMENT_PADDING) continue;
            int type = e.getType().getGlType();
            if (e == DefaultVertexFormat.ELEMENT_UV1 || e == DefaultVertexFormat.ELEMENT_UV2) {
                glVertexAttribIFormat(i, e.getCount(), type, format.getOffset(i));
            } else {
                boolean normalized = e == DefaultVertexFormat.ELEMENT_COLOR || e == DefaultVertexFormat.ELEMENT_NORMAL;
                glVertexAttribFormat(i, e.getCount(), type, normalized, format.getOffset(i));
            }
            glVertexAttribBinding(i, 0);
            glEnableVertexAttribArray(i);
        }
    }

    public static boolean submit(BufferBuilder.RenderedBuffer buffer) {
        if (disabled || !ComputePolicy.inWorldPass() || busyFrame == FrameClock.frame()
                || buffer.isEmpty() || !RenderSystem.isOnRenderThread()) return false;
        var state = buffer.drawState();
        VertexFormat format = state.format();
        VertexFormat.Mode mode = state.mode();
        boolean body = format == DefaultVertexFormat.NEW_ENTITY
                && (mode == VertexFormat.Mode.TRIANGLES
                || (AwakeConfig.INSTANCE.oculusPersistentUploads && mode == VertexFormat.Mode.QUADS));
        boolean textQuad = format == DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP && mode == VertexFormat.Mode.QUADS;
        if (!body && !textQuad) return false;
        ShaderInstance shader = RenderSystem.getShader();
        if (state.indexOnly() || shader == null || shader.getClass() != ShaderInstance.class
                || shader.getVertexFormat() != format) return false;

        int offset;
        try {
            if (!modeChecked) {
                modeChecked = true;
                if (!admit()) return false;
            }
            if (oculusMode) {
                if (!OculusSegmentSort.irisShadersOff()) {
                    if (stream != null) reset();
                    return false;
                }
                if (ImmediatelyFastProbe.isBatching()) return false;
            }
            if (stream == null) {
                stream = new MappedStream(4 << 20);
                AwakeConfig.LOGGER.info("Enabled persistent world uploads (three 4 MiB pages, oculusMode={})", oculusMode);
            }
            offset = upload(buffer, state);
        } catch (RuntimeException | LinkageError failure) {
            disabled = true;
            reset();
            AwakeConfig.LOGGER.warn("Persistent upload unavailable. Restoring immediate buffers.", failure);
            return false;
        }
        if (offset < 0) {
            if (RenderStats.ENABLED) RenderStats.streamFallbacks++;
            busyFrame = FrameClock.frame();
            return false;
        }
        BufferUploader.invalidate();
        try {
            StreamDraw target = body ? entity : text;
            if (target != null) target.bind();
            else if (body) target = entity = new StreamDraw(format);
            else target = text = new StreamDraw(format);
            target.prepare(state, stream.id, offset);
            if (RenderStats.ENABLED) RenderStats.streamDraws++;
            target.drawWithShader(RenderSystem.getModelViewMatrix(), RenderSystem.getProjectionMatrix(), shader);
        } finally {
            VertexBuffer.unbind();
            buffer.release();
        }
        return true;
    }

    private static int upload(BufferBuilder.RenderedBuffer buffer, BufferBuilder.DrawState state) {
        if (buffer instanceof BufferBuilderAccess.Rendered rendered
                && rendered.awake$owner() instanceof BufferBuilderAccess owner) {
            ByteBuffer backing = owner.awake$buffer();
            if (backing != null && backing.isDirect()) {
                int pointer = rendered.awake$pointer();
                int vStart = pointer + state.vertexBufferStart();
                int vBytes = state.vertexBufferEnd() - state.vertexBufferStart();
                int iStart = state.sequentialIndex() ? 0 : pointer + state.indexBufferStart();
                int iBytes = state.sequentialIndex() ? 0 : state.indexBufferEnd() - state.indexBufferStart();
                return stream.uploadDirect(backing, vStart, vBytes, iStart, iBytes);
            }
        }
        ByteBuffer indices = state.sequentialIndex() ? null : buffer.indexBuffer();
        return stream.upload(buffer.vertexBuffer(), indices);
    }

    private static boolean admit() {
        if (!GL.getCapabilities().OpenGL44) {
            disabled = true;
            AwakeConfig.LOGGER.info("Keeping conventional uploads: OpenGL 4.4 unavailable");
            return false;
        }
        boolean stock = FeedbackSkinning.available()
                && TriangleCenter.stockBuilderHooks()
                && StockRenderTypes.stockHooks(BufferUploader.class)
                && StockRenderTypes.stockHooks(VertexBuffer.class)
                && StockRenderTypes.stockHooks(ShaderInstance.class);
        if (stock) {
            oculusMode = false;
            return true;
        }
        if (AwakeConfig.INSTANCE.oculusPersistentUploads && OculusUploadSupport.VERIFIED) {
            oculusMode = true;
            return true;
        }
        disabled = true;
        AwakeConfig.LOGGER.info("Keeping conventional uploads: compatible renderer={}, stock builder={}, uploader={}, buffer={}, shader={}, oculusOptIn={}",
                FeedbackSkinning.available(), TriangleCenter.stockBuilderHooks(),
                StockRenderTypes.stockHooks(BufferUploader.class), StockRenderTypes.stockHooks(VertexBuffer.class),
                StockRenderTypes.stockHooks(ShaderInstance.class), AwakeConfig.INSTANCE.oculusPersistentUploads);
        return false;
    }

    void prepare(BufferBuilder.DrawState state, int id, int offset) {
        this.state = state;
        indexOffset = (long) offset + state.vertexBufferSize();
        glBindVertexBuffer(0, id, offset, state.format().getVertexSize());
        if (!state.sequentialIndex()) glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, id);
    }

    @Override public void draw() {
        if (!state.sequentialIndex()) {
            glDrawElements(GL_TRIANGLES, state.indexCount(), state.indexType().asGLType, indexOffset);
        } else if (state.mode() == VertexFormat.Mode.TRIANGLES) {
            glDrawArrays(GL_TRIANGLES, 0, state.vertexCount());
        } else {
            var shared = RenderSystem.getSequentialBuffer(state.mode());
            shared.bind(state.indexCount());
            glDrawElements(GL_TRIANGLES, state.indexCount(), shared.type().asGLType, 0L);
        }
    }

    public static void reset() {
        if (!RenderSystem.isOnRenderThread()) {
            RenderSystem.recordRenderCall(StreamDraw::reset);
            return;
        }
        if (entity != null) entity.close();
        if (text != null) text.close();
        if (stream != null) stream.close();
        entity = text = null;
        stream = null;
    }

    static boolean supportedOculusUploadHooks(BiPredicate<String, String> hasVersion, Predicate<String> isLoaded,
                                              boolean optifineClass, Set<String> builderHooks,
                                              Set<String> uploaderHooks, Set<String> vertexBufferHooks,
                                              Set<String> shaderHooks) {
        if (optifineClass || isLoaded.test("iris") || isLoaded.test("vulkanmod") || isLoaded.test("optifine")) return false;
        if (!hasVersion.test("oculus", "1.8.0") || !hasVersion.test("epicfight", "20.14.17")) return false;
        if (!OculusSegmentSort.supportedBuilderHooks(hasVersion, builderHooks)) return false;
        for (String name : uploaderHooks) {
            if (!name.equals(IF_BUFFER_RENDERER) || !hasVersion.test("immediatelyfast", "1.5.5")) return false;
        }
        for (String name : vertexBufferHooks) {
            boolean ok = switch (name) {
                case OCULUS_VERTEX_BUFFER -> true;
                case EMBEDDIUM_VERTEX_BUFFER -> hasVersion.test("embeddium", "0.3.31");
                case IF_VERTEX_BUFFER -> hasVersion.test("immediatelyfast", "1.5.5");
                default -> false;
            };
            if (!ok) return false;
        }
        return ShaderSamplers.supportedShaderHooks(hasVersion, isLoaded, shaderHooks);
    }

    private static final class OculusUploadSupport {
        static final boolean VERIFIED = verify();

        private static boolean verify() {
            try {
                ModList mods = ModList.get();
                if (mods == null) return false;
                boolean optifineClass = StreamDraw.class.getClassLoader().getResource("net/optifine/Config.class") != null;
                boolean hooksOk = supportedOculusUploadHooks(
                        (id, ver) -> TranslucentBatch.version(mods, id, ver),
                        mods::isLoaded,
                        optifineClass,
                        StockRenderTypes.foreignHooks(BufferBuilder.class),
                        StockRenderTypes.foreignHooks(BufferUploader.class),
                        StockRenderTypes.foreignHooks(VertexBuffer.class),
                        StockRenderTypes.foreignHooks(ShaderInstance.class));
                if (!hooksOk || !OculusSegmentSort.irisProbeAvailable()) return false;
                return !mods.isLoaded("immediatelyfast") || ImmediatelyFastProbe.AVAILABLE;
            } catch (RuntimeException | LinkageError failure) {
                AwakeConfig.LOGGER.warn("Oculus persistent upload verification failed", failure);
                return false;
            }
        }
    }

    private static final class ImmediatelyFastProbe {
        private static final MethodHandle IS_DRAWING;
        private static final MethodHandle FILL_CONSUMER;
        private static final MethodHandle HAS_DATA;
        static final boolean AVAILABLE;
        private static boolean failed;

        static {
            MethodHandle isDrawing = null, fillConsumer = null, hasData = null;
            boolean loaded = false;
            try {
                ModList mods = ModList.get();
                loaded = mods != null && mods.isLoaded("immediatelyfast");
                if (loaded) {
                    ClassLoader loader = StreamDraw.class.getClassLoader();
                    Class<?> buffer = Class.forName("net.raphimc.immediatelyfast.feature.batching.BatchingBuffer", false, loader);
                    Class<?> buffers = Class.forName("net.raphimc.immediatelyfast.feature.batching.BatchingBuffers", false, loader);
                    Field drawingField = buffer.getField("IS_DRAWING");
                    Field fillField = buffers.getField("FILL_CONSUMER");
                    MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                    isDrawing = lookup.unreflectGetter(drawingField).asType(MethodType.methodType(boolean.class));
                    fillConsumer = lookup.unreflectGetter(fillField).asType(MethodType.methodType(Object.class));
                    hasData = lookup.unreflect(buffers.getMethod("hasDataToDraw")).asType(MethodType.methodType(boolean.class));
                }
            } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
                isDrawing = fillConsumer = hasData = null;
            }
            IS_DRAWING = isDrawing;
            FILL_CONSUMER = fillConsumer;
            HAS_DATA = hasData;
            AVAILABLE = !loaded || (IS_DRAWING != null && FILL_CONSUMER != null && HAS_DATA != null);
        }

        static boolean isBatching() {
            if (IS_DRAWING == null) return false;
            if (failed) return true;
            try {
                return !(boolean) IS_DRAWING.invokeExact()
                        && FILL_CONSUMER.invokeExact() != null
                        && (boolean) HAS_DATA.invokeExact();
            } catch (Throwable failure) {
                failed = true;
                AwakeConfig.LOGGER.warn("ImmediatelyFast batching check failed, falling back to immediate upload", failure);
                return true;
            }
        }
    }
}
