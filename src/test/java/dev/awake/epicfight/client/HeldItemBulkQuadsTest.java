// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.awake.epicfight.client.held.HeldItemBulkQuads;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class HeldItemBulkQuadsTest {
    @Test
    void packQuadMatchesStockIndigoBufferBuilderBytesBitForBit() {
        Matrix4f[] mats = {
                new Matrix4f(),
                new Matrix4f().translate(-3.5F, 1.25F, 4.75F).rotateXYZ(0.4F, -1.1F, 0.7F).scale(2.0F, 0.5F, 1.25F),
                new Matrix4f().translate(0.5F, -2.0F, 0.25F).rotateY((float) Math.PI / 3).scale(-1.0F, 3.0F, 0.25F),
                new Matrix4f().perspective((float) Math.toRadians(60), 1.5F, 0.05F, 100.0F).translate(0.0F, 0.0F, -2.0F)
        };
        int[] overlays = {0x000A0000, 0x000A0003, 0x00030005};
        int[][] colorSets = {
                {0xFFFFFFFF, 0xFF00FF00, 0x80123456, 0x00AABBCC},
                {0xF5E07122, 0x40112233, 0xFF000000, 0x7FFFFFFF}
        };
        int[][] lightSets = {
                {0x00F000F0, 0x00000000, 0x00E000A0, 0x004000F0},
                {0x00100020, 0x00F00000, 0x000000F0, 0x00B000C0}
        };
        float[] x = {-0.5F, -0.25F, 0.75F, 1.125F};
        float[] y = {0.0F, 1.0F, 1.25F, -0.5F};
        float[] z = {0.125F, 0.375F, -0.25F, -0.5F};
        float[] u = {0.0625F, 0.0625F, 0.9375F, 0.9375F};
        float[] v = {0.125F, 0.875F, 0.875F, 0.125F};
        float[] nx = {0.0F, 0.6F, -0.28F, 0.5F};
        float[] ny = {1.0F, -0.8F, 0.96F, -0.5F};
        float[] nz = {0.0F, 0.0F, 0.0F, 0.70710677F};

        BufferBuilder stock = new BufferBuilder(4096);
        BufferBuilder packed = new BufferBuilder(4096);
        try {
            stock.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
            packed.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
            ByteBuffer out = ByteBuffer.allocateDirect(HeldItemBulkQuads.QUAD_BYTES).order(ByteOrder.nativeOrder());
            int totalQuads = 0;

            for (Matrix4f mat : mats) {
                Matrix3f normMat = new Matrix3f(mat).invert().transpose();
                for (int overlay : overlays) {
                    for (int[] colors : colorSets) {
                        for (int[] lights : lightSets) {
                            for (boolean vertexNormals : new boolean[]{false, true}) {
                                float fnx = 0.36F, fny = 0.48F, fnz = -0.8F;
                                emitIndigoStock(stock, mat, normMat, overlay, vertexNormals, fnx, fny, fnz,
                                        x, y, z, colors, u, v, lights, nx, ny, nz);
                                HeldItemBulkQuads.packQuad(out, mat, normMat, overlay, vertexNormals, fnx, fny, fnz,
                                        x, y, z, colors, u, v, lights, nx, ny, nz);
                                assertEquals(0, out.position());
                                assertEquals(HeldItemBulkQuads.QUAD_BYTES, out.limit());
                                for (int vIdx = 0; vIdx < 4; vIdx++) {
                                    assertEquals((byte) 0, out.get(vIdx * HeldItemBulkQuads.STRIDE + HeldItemBulkQuads.STRIDE - 1));
                                }
                                packed.putBulkData(out);
                                totalQuads++;
                            }
                        }
                    }
                }
            }

            Random random = new Random(0xC02017);
            int[] color = new int[4];
            int[] light = new int[4];
            for (int quad = 0; quad < 128; quad++) {
                Matrix4f mat = new Matrix4f().translation(random.nextFloat(), random.nextFloat(), random.nextFloat())
                        .rotateXYZ(random.nextFloat(), random.nextFloat(), random.nextFloat())
                        .scale((random.nextBoolean() ? -1 : 1) * (random.nextFloat() + 0.1F),
                                random.nextFloat() + 0.1F, random.nextFloat() + 0.1F);
                Matrix3f normMat = new Matrix3f(mat).invert().transpose();
                for (int i = 0; i < 4; i++) {
                    x[i] = random.nextFloat(-2.0F, 2.0F);
                    y[i] = random.nextFloat(-2.0F, 2.0F);
                    z[i] = random.nextFloat(-2.0F, 2.0F);
                    nx[i] = random.nextFloat(-1.0F, 1.0F);
                    ny[i] = random.nextFloat(-1.0F, 1.0F);
                    nz[i] = random.nextFloat(-1.0F, 1.0F);
                    u[i] = random.nextFloat();
                    v[i] = random.nextFloat();
                    color[i] = random.nextInt();
                    light[i] = random.nextInt();
                }
                int overlay = random.nextInt();
                boolean vertexNormals = random.nextBoolean();
                emitIndigoStock(stock, mat, normMat, overlay, vertexNormals, nx[0], ny[0], nz[0],
                        x, y, z, color, u, v, light, nx, ny, nz);
                HeldItemBulkQuads.packQuad(out, mat, normMat, overlay, vertexNormals, nx[0], ny[0], nz[0],
                        x, y, z, color, u, v, light, nx, ny, nz);
                packed.putBulkData(out);
                totalQuads++;
            }

            stock.setQuadSorting(VertexSorting.DISTANCE_TO_ORIGIN);
            packed.setQuadSorting(VertexSorting.DISTANCE_TO_ORIGIN);
            BufferBuilder.RenderedBuffer expected = stock.end();
            BufferBuilder.RenderedBuffer actual = packed.end();
            try {
                ByteBuffer left = expected.vertexBuffer();
                ByteBuffer right = actual.vertexBuffer();
                assertEquals(totalQuads * 4, expected.drawState().vertexCount());
                assertEquals(totalQuads * 4, actual.drawState().vertexCount());
                assertEquals(left.remaining(), right.remaining());
                assertEquals(totalQuads * HeldItemBulkQuads.QUAD_BYTES, right.remaining());
                assertEquals(expected.indexBuffer(), actual.indexBuffer());
                for (int i = 0; i < left.remaining(); i++) {
                    if (i % HeldItemBulkQuads.STRIDE != HeldItemBulkQuads.STRIDE - 1) {
                        assertEquals(left.get(left.position() + i), right.get(right.position() + i), "Mismatch at byte " + i);
                    }
                }
            } finally {
                expected.release();
                actual.release();
            }
        } finally {
            stock.discard();
            packed.discard();
        }
    }

    @Test
    void bulkAppendFailureCannotReturnToStockEmission() throws Exception {
        ClassNode clazz = new ClassNode();
        new ClassReader(HeldItemBulkQuads.class.getName()).accept(clazz, 0);
        var method = clazz.methods.stream().filter(candidate -> candidate.name.equals("tryEmit")).findFirst().orElseThrow();
        var instructions = method.instructions.toArray();
        var append = Arrays.stream(instructions)
                .filter(insn -> insn instanceof MethodInsnNode call && call.name.equals("putBulkData"))
                .findFirst().orElseThrow();
        int appendIndex = method.instructions.indexOf(append);
        assertTrue(method.tryCatchBlocks.stream().noneMatch(handler -> appendIndex >= method.instructions.indexOf(handler.start)
                && appendIndex < method.instructions.indexOf(handler.end)));
    }

    @Test
    void rejectsNonDirectOrUndersizedBuffer() {
        Matrix4f mat = new Matrix4f();
        Matrix3f norm = new Matrix3f();
        float[] z4 = new float[4];
        int[] i4 = new int[4];

        ByteBuffer heap = ByteBuffer.allocate(HeldItemBulkQuads.QUAD_BYTES).order(ByteOrder.nativeOrder());
        assertThrows(IllegalArgumentException.class, () ->
                HeldItemBulkQuads.packQuad(heap, mat, norm, 0, false, 0, 1, 0, z4, z4, z4, i4, z4, z4, i4, z4, z4, z4));

        ByteBuffer small = ByteBuffer.allocateDirect(HeldItemBulkQuads.QUAD_BYTES - 1).order(ByteOrder.nativeOrder());
        assertThrows(IllegalArgumentException.class, () ->
                HeldItemBulkQuads.packQuad(small, mat, norm, 0, false, 0, 1, 0, z4, z4, z4, i4, z4, z4, i4, z4, z4, z4));
    }

    @Test
    void acceptsOnlyKnownIndigoHooksAndOculusShadersOffState() {
        String tracker = "me.jellysquid.mods.sodium.mixin.modcompat.fabric_renderer_indigo.ItemRenderContextMixin";
        assertTrue(HeldItemBulkQuads.knownHooks(java.util.Set.of()));
        assertTrue(HeldItemBulkQuads.knownHooks(java.util.Set.of(tracker)));
        assertFalse(HeldItemBulkQuads.knownHooks(java.util.Set.of(tracker, "addon.ExtraHook")));
        assertFalse(HeldItemBulkQuads.knownHooks(java.util.Set.of("unknown")));
        assertTrue(HeldItemBulkQuads.allowsOculusState(false, false, false));
        assertTrue(HeldItemBulkQuads.allowsOculusState(true, true, true));
        assertFalse(HeldItemBulkQuads.allowsOculusState(true, true, false));
        assertFalse(HeldItemBulkQuads.allowsOculusState(true, false, true));
    }

    private static void emitIndigoStock(VertexConsumer consumer, Matrix4f mat, Matrix3f normMat, int overlay,
                                        boolean hasVertexNormals, float faceNx, float faceNy, float faceNz,
                                        float[] x, float[] y, float[] z, int[] color,
                                        float[] u, float[] v, int[] light,
                                        float[] nx, float[] ny, float[] nz) {
        Vector4f posVec = new Vector4f();
        Vector3f normalVec = new Vector3f();
        if (!hasVertexNormals) {
            normalVec.set(faceNx, faceNy, faceNz);
            normalVec.mul(normMat);
        }
        for (int i = 0; i < 4; i++) {
            posVec.set(x[i], y[i], z[i], 1.0F);
            posVec.mul(mat);
            consumer.vertex(posVec.x(), posVec.y(), posVec.z());
            int c = color[i];
            consumer.color((c >>> 16) & 0xFF, (c >>> 8) & 0xFF, c & 0xFF, (c >>> 24) & 0xFF);
            consumer.uv(u[i], v[i]);
            consumer.overlayCoords(overlay);
            consumer.uv2(light[i]);
            if (hasVertexNormals) {
                normalVec.set(nx[i], ny[i], nz[i]);
                normalVec.mul(normMat);
            }
            consumer.normal(normalVec.x(), normalVec.y(), normalVec.z());
            consumer.endVertex();
        }
    }
}
