// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.sun.management.ThreadMXBean;
import dev.awake.epicfight.KernelBenchmark;
import net.minecraft.resources.ResourceLocation;
import yesman.epicfight.api.asset.JsonAssetLoader;
import yesman.epicfight.api.client.model.Mesh;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.io.IOException;
import java.util.Objects;

public final class RetainedGeometryBenchmark {
    private static final int ACTORS = 64;
    private static final int DRAWS = 8_192;

    private RetainedGeometryBenchmark() {}

    public static void run(ThreadMXBean allocation) throws Throwable {
        JsonAssetLoader biped = model("entity/biped");
        Armature armature = biped.loadArmature(Armature::new);
        SkinnedMesh player = biped.loadSkinnedMesh(SkinnedMesh::new);
        SkinnedMesh zombie = model("entity/biped_old_texture").loadSkinnedMesh(SkinnedMesh::new);
        RetainedGeometry compiledLayouts = new RetainedGeometry(part -> part.getVanillaPartTransform() == null);
        Workload indexedBody = new Workload(player, armature, 1, null, false);
        Workload compiledBody = new Workload(player, armature, 1, compiledLayouts, true);
        KernelBenchmark.compare("biped_changing_pose", "awake_05_indexed", allocation, DRAWS,
                i -> indexedBody.draw(), i -> compiledBody.draw());
        BufferWorkload stockSubmit = new BufferWorkload(player, armature, compiledLayouts, false);
        BufferWorkload bulkSubmit = new BufferWorkload(player, armature, compiledLayouts, true);
        KernelBenchmark.compare("biped_buffer_builder", "awake_06_vertex_calls", allocation, DRAWS,
                i -> stockSubmit.draw(), i -> bulkSubmit.draw());
        compare("biped_idle", allocation, player, armature, 8);
        compare("biped_short_idle", allocation, player, armature, 3);
        compare("biped_forced_refresh", allocation, player, armature, 1);
        compare("zombie_idle", allocation, zombie, armature, 8);
        SkinnedMesh armor = model("armor/chestplate").loadSkinnedMesh(SkinnedMesh::new);
        RetainedGeometry layouts = new RetainedGeometry(part -> part.getVanillaPartTransform() == null);
        if (layouts.layout(armor) == null) throw new IllegalStateException("Stock chestplate fixture rejected");
        ArmorWorkload ordinary = new ArmorWorkload(armor, armature.deepCopy(), null);
        ArmorWorkload reused = new ArmorWorkload(armor, armature.deepCopy(), new CpuSkinning.ArmorPass(layouts));
        KernelBenchmark.compare("armor_base_trim_glint", "awake_04_indexed", allocation, DRAWS, ordinary::draw, reused::draw);
    }

    private static void compare(String name, ThreadMXBean allocation, SkinnedMesh mesh, Armature armature,
                                int framesPerPose) throws Throwable {
        Workload indexed = new Workload(mesh, armature, framesPerPose, null, false);
        RetainedGeometry cache = new RetainedGeometry(part -> part.getVanillaPartTransform() == null);
        if (cache.layout(mesh) == null) throw new IllegalStateException("Stock fixture rejected: " + name);
        Workload retained = new Workload(mesh, armature, framesPerPose, cache, false);
        KernelBenchmark.compare(name, "awake_03_indexed", allocation, DRAWS, i -> indexed.draw(), i -> retained.draw());
    }

    private static JsonAssetLoader model(String model) throws IOException {
        var id = ResourceLocation.fromNamespaceAndPath("epicfight", "animmodels/" + model + ".json");
        try (var input = Objects.requireNonNull(RetainedGeometryBenchmark.class.getResourceAsStream(
                "/assets/" + id.getNamespace() + "/" + id.getPath()), model)) {
            return new JsonAssetLoader(input, id);
        }
    }

    private static final class ArmorWorkload {
        private final SkinnedMesh mesh;
        private final Armature armature;
        private final CpuSkinning.ArmorPass pass;
        private final PoseStack view = new PoseStack();
        private double checksum;
        private final Mesh.DrawingFunction sink = (consumer, x, y, z, nx, ny, nz, light, r, g, b, a, u, v, overlay) ->
                checksum += x + 3.0 * y + 5.0 * z + nx + 3.0 * ny + 5.0 * nz + u + v + overlay;

        ArmorWorkload(SkinnedMesh mesh, Armature armature, CpuSkinning.ArmorPass pass) {
            this.mesh = mesh;
            this.armature = armature;
            this.pass = pass;
            view.translate(2, 1, 4);
        }

        double draw(int step) {
            OpenMatrix4f[] poses = armature.getPoseMatrices();
            int joint = mesh.affectingJointIndices()[0][0];
            poses[joint].m30 = (step & 7) * 0.03125F;
            checksum = 0;
            if (pass != null) pass.begin(mesh);
            for (int material = 0; material < 3; material++) {
                boolean drew = pass == null
                        ? CpuSkinning.draw(mesh, view, null, sink, 42, 1, 1, 1, 1, material, armature, poses, null, 0)
                        : CpuSkinning.drawArmor(mesh, view, null, sink, 42, 1, 1, 1, 1, material, armature, poses, pass);
                if (!drew) throw new IllegalStateException("Stock armor fixture failed to render");
            }
            return checksum;
        }
    }

    // Real BufferBuilder with the packaged biped: per-vertex calls against one staged copy per draw.
    private static final class BufferWorkload {
        private final SkinnedMesh mesh;
        private final Armature[] actors = new Armature[ACTORS];
        private final PoseStack[] views = new PoseStack[ACTORS];
        private final RetainedGeometry layouts;
        private final boolean bulk;
        private final BufferBuilder buffer = new BufferBuilder(1 << 20);
        private final int movingJoint;
        private int draws;

        private BufferWorkload(SkinnedMesh mesh, Armature armature, RetainedGeometry layouts, boolean bulk) {
            this.mesh = mesh;
            this.layouts = layouts;
            this.bulk = bulk;
            movingJoint = mesh.affectingJointIndices()[0][0];
            for (int i = 0; i < ACTORS; i++) {
                actors[i] = armature.deepCopy();
                views[i] = new PoseStack();
                views[i].translate(0.5 * i, -2, 5);
            }
        }

        private double draw() {
            if (!buffer.building()) buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
            int actor = draws % ACTORS;
            OpenMatrix4f[] poses = actors[actor].getPoseMatrices();
            poses[movingJoint].m30 = (draws++ / ACTORS & 7) * 0.015625F;
            BulkVertices.suppressed = !bulk;
            try {
                if (!CpuSkinning.drawCompiled(mesh, views[actor], buffer, Mesh.DrawingFunction.NEW_ENTITY, 0xF000F0,
                        1, 1, 1, 1, 0, actors[actor], poses, layouts)) {
                    throw new IllegalStateException("Stock CPU fixture failed to render");
                }
            } finally {
                BulkVertices.suppressed = false;
            }
            if ((draws & (ACTORS - 1)) == 0) buffer.end().release();
            return draws;
        }
    }

    private static final class Workload {
        private final SkinnedMesh mesh;
        private final Armature[] actors = new Armature[ACTORS];
        private final PoseStack[] views = new PoseStack[ACTORS];
        private final int drawsPerPose, movingJoint;
        private final RetainedGeometry cache;
        private final boolean compiled;
        private int draws;
        private double checksum;
        private final Mesh.DrawingFunction sink = (consumer, x, y, z, nx, ny, nz, light, r, g, b, a, u, v, overlay) ->
                checksum += x + 3.0 * y + 5.0 * z + nx + 3.0 * ny + 5.0 * nz + u + v;

        private Workload(SkinnedMesh mesh, Armature armature, int framesPerPose, RetainedGeometry cache, boolean compiled) {
            this.mesh = mesh;
            this.cache = cache;
            this.compiled = compiled;
            drawsPerPose = framesPerPose * ACTORS;
            movingJoint = mesh.affectingJointIndices()[0][0];
            for (int i = 0; i < ACTORS; i++) {
                actors[i] = armature.deepCopy();
                views[i] = new PoseStack();
                views[i].translate(0.5 * i, -2, 5);
                views[i].scale(0.9F, 1.0F, 1.1F);
            }
        }

        private double draw() {
            int actor = draws % ACTORS;
            // The forced-refresh case measures the miss cost that the world renderer normally avoids.
            RetainedGeometry selected = drawsPerPose == ACTORS || draws % drawsPerPose >= ACTORS ? cache : null;
            OpenMatrix4f[] poses = actors[actor].getPoseMatrices();
            poses[movingJoint].m30 = (draws++ / drawsPerPose & 7) * 0.015625F;
            checksum = 0;
            boolean rendered = compiled
                    ? CpuSkinning.drawCompiled(mesh, views[actor], null, sink, 42, 1, 1, 1, 1, 0, actors[actor], poses, selected)
                    : CpuSkinning.draw(mesh, views[actor], null, sink, 42, 1, 1, 1, 1, 0, actors[actor], poses, selected, actor);
            if (!rendered) {
                throw new IllegalStateException("Stock CPU fixture failed to render");
            }
            return checksum;
        }
    }
}
