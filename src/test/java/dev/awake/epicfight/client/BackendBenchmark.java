// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import yesman.epicfight.api.client.model.Mesh;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.client.renderer.shader.compute.VanillaComputeShaderSetup;
import yesman.epicfight.client.renderer.shader.compute.backend.program.ComputeProgram;
import yesman.epicfight.client.renderer.shader.compute.backend.program.ComputeShader;
import yesman.epicfight.client.renderer.shader.compute.loader.ComputeShaderProvider;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;

import static org.lwjgl.opengl.GL44C.*;

/** Identical changing cutout draws in a hidden context. No world, sorting, Forge mixins or presentation. */
final class BackendBenchmark extends VanillaComputeShaderSetup {
    private static final int DRAWS = 80 * 40;
    private final SkinnedMesh mesh;
    private final Armature rig;
    private final PoseStack view = new PoseStack();
    private final BufferBuilder builder = new BufferBuilder(65536);
    private final RetainedGeometry layouts = new RetainedGeometry(p -> p.getVanillaPartTransform() == null);
    private final int moving;

    private BackendBenchmark(SkinnedMesh mesh, Armature rig) {
        super(mesh);
        this.mesh = mesh;
        this.rig = rig;
        moving = mesh.affectingJointIndices()[0][0];
        Arrays.fill(hiddenFlags, 0);
        hiddenFlagsBO.updateAll();
        glBindVertexArray(vaoId());
        bindBufferFormat(DefaultVertexFormat.NEW_ENTITY);
    }

    static void run() throws Exception {
        RenderSystem.initRenderThread();
        ComputeShader shader = new ComputeShader();
        try (var input = Objects.requireNonNull(BackendBenchmark.class.getResourceAsStream(
                "/assets/epicfight/shaders/compute/vanilla_mesh_transformer.comp"))) {
            shader.setShaderSource(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
        shader.compileShader();
        if (!shader.isCompiled()) throw new AssertionError(shader.getInfoLog());
        var program = new ComputeProgram(GL_SHADER_STORAGE_BARRIER_BIT | GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT);
        ComputeShaderProvider.meshComputeVanilla = program;
        program.attachShader(shader);
        program.linkProgram();
        shader.delete();
        if (!program.isLinked()) throw new AssertionError(program.getInfoLog());
        int graphics = GpuSkinningBenchmark.graphics(false, "void main(){gl_Position = corner;}");
        var mesh = BodyStageBenchmark.model("armor/chestplate").loadSkinnedMesh(SkinnedMesh::new);
        var bench = new BackendBenchmark(mesh, BodyStageBenchmark.model("entity/biped").loadArmature(Armature::new));
        glEnable(GL_RASTERIZER_DISCARD);
        try {
            bench.measure(graphics);
        } finally {
            glUseProgram(0);
            glDeleteProgram(graphics);
            bench.destroyBuffers();
            bench.outVertexAttrBO.close();
            POSE_BO.close();
            ComputeShaderProvider.clear();
        }
    }

    private void measure(int graphics) {
        verify();
        String[] names = {"cpu_buffer_data", "cpu_mapped", "epic_compute"};
        double[][] elapsed = new double[3][9];
        int misses = 0;
        try (var vanilla = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
             var ring = new MappedStream(4 << 20);
             var upload = new StreamDraw(DefaultVertexFormat.NEW_ENTITY)) {
            for (int round = -3; round < 9; round++) {
                for (int slot = 0; slot < 3; slot++) {
                    int mode = Math.floorMod(round + slot, 3);
                    glUseProgram(graphics);
                    glFinish();
                    long start = System.nanoTime();
                    for (int draw = 0; draw < DRAWS; draw++) {
                        pose(draw);
                        if (mode == 2) {
                            compute();
                            glUseProgram(graphics);
                            glDrawArrays(GL_TRIANGLES, 0, vertexCount());
                        } else {
                            var data = cpu();
                            if (mode == 1) {
                                int offset = ring.upload(data.vertexBuffer(), null);
                                if (offset >= 0) {
                                    upload.bind();
                                    upload.prepare(data.drawState(), ring.id, offset);
                                    upload.draw();
                                    data.release();
                                    continue;
                                }
                                misses++;
                            }
                            vanilla.bind();
                            vanilla.upload(data);
                            vanilla.draw();
                        }
                    }
                    glFinish();
                    if (round >= 0) elapsed[mode][round] = (System.nanoTime() - start) / (double) DRAWS;
                    if (glGetError() != GL_NO_ERROR) throw new AssertionError(names[mode]);
                }
            }
        }
        System.out.println(glGetString(GL_RENDERER) + ", cutout chestplate corners=" + vertexCount() + ", busy fallbacks=" + misses);
        for (int i = 0; i < 3; i++) {
            Arrays.sort(elapsed[i]);
            System.out.printf("%s ns/draw median %.1f, range %.1f..%.1f%n", names[i], elapsed[i][4], elapsed[i][0], elapsed[i][8]);
        }
    }

    private void pose(int draw) {
        rig.getPoseMatrices()[moving].m30 = (draw & 63) / 512.0F;
        view.last().pose().translation(draw % 10, -1, -12 - draw % 8);
    }

    private BufferBuilder.RenderedBuffer cpu() {
        builder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
        if (!CpuSkinning.drawCompiled(mesh, view, builder, Mesh.DrawingFunction.NEW_ENTITY, 0xF000F0,
                1, 1, 1, 1, 0, rig, rig.getPoseMatrices(), layouts)) throw new AssertionError("CPU draw");
        return builder.end();
    }

    private void compute() {
        var poses = rig.getPoseMatrices();
        for (int j = 0; j < poses.length; j++) TOTAL_POSES[j].load(poses[j]).mulBack(rig.searchJointById(j).getToOrigin());
        int count = poses.length + mesh.getAllParts().size();
        for (int j = poses.length; j < count; j++) TOTAL_POSES[j].setIdentity();
        POSE_BO.updateFromTo(0, count);
        glBindVertexArray(vaoId());
        applyComputeShader(view, 1, 1, 1, 1, 0, 0xF000F0, poses.length);
    }

    private void verify() {
        var gpu = ByteBuffer.allocateDirect(vertexCount() * 48).order(ByteOrder.nativeOrder());
        for (int draw : new int[]{0, 13, 63}) {
            pose(draw);
            compute();
            glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT);
            glBindBuffer(GL_COPY_READ_BUFFER, outVertexAttrBO.glSSBO);
            glGetBufferSubData(GL_COPY_READ_BUFFER, 0, gpu);
            var data = cpu();
            var cpu = data.vertexBuffer().order(ByteOrder.nativeOrder());
            if (data.drawState().vertexCount() != vertexCount()) throw new AssertionError("corner count");
            for (int i = 0; i < vertexCount(); i++) {
                for (int axis = 0; axis < 3; axis++) {
                    float delta = cpu.getFloat(i * 36 + axis * 4) - gpu.getFloat(i * 48 + axis * 4);
                    if (!(Math.abs(delta) < 1e-4F)) throw new AssertionError("position mismatch " + i + ": " + delta);
                }
            }
            data.release();
        }
    }
}
