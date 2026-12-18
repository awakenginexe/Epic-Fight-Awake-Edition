// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import org.joml.Vector3f;
import net.minecraft.resources.ResourceLocation;
import yesman.epicfight.api.asset.JsonAssetLoader;
import yesman.epicfight.api.client.model.Mesh;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.io.IOException;
import java.util.Locale;
import java.util.Objects;

/** Times the stages of one compiled player-body draw on Epic Fight's packaged biped without launching Minecraft. */
public final class BodyStageBenchmark {
    private static final int ACTORS = 64;
    private static volatile double sink;

    private BodyStageBenchmark() {}

    public static void main(String[] args) throws Throwable {
        Locale.setDefault(Locale.ROOT);
        JsonAssetLoader biped = model("entity/biped");
        Armature armature = biped.loadArmature(Armature::new);
        SkinnedMesh player = biped.loadSkinnedMesh(SkinnedMesh::new);
        RetainedGeometry layouts = new RetainedGeometry(part -> part.getVanillaPartTransform() == null);
        RetainedGeometry.Layout layout = layouts.layout(player);
        if (layout == null) throw new IllegalStateException("Biped layout rejected");
        System.out.printf("samples=%d sharedPositions=%d sharedNormals=%d parts=%d%n", layout.samples.length,
                layout.sharedPositions, layout.sharedNormals, layout.parts.length);

        Armature[] actors = new Armature[ACTORS];
        PoseStack[] views = new PoseStack[ACTORS];
        for (int i = 0; i < ACTORS; i++) {
            actors[i] = armature.deepCopy();
            views[i] = new PoseStack();
            views[i].translate(0.5 * i, -2, 5);
            views[i].scale(0.9F, 1.0F, 1.1F);
        }
        BufferBuilder buffer = new BufferBuilder(1 << 20);
        int moving = player.affectingJointIndices()[0][0];
        int[] draws = {0};
        Stage full = () -> {
            if (!buffer.building()) buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
            int actor = draws[0] % ACTORS;
            OpenMatrix4f[] poses = actors[actor].getPoseMatrices();
            poses[moving].m30 = (draws[0]++ / ACTORS & 7) * 0.015625F;
            if (!CpuSkinning.drawCompiled(player, views[actor], buffer, Mesh.DrawingFunction.NEW_ENTITY, 0xF000F0,
                    1, 1, 1, 1, 0, actors[actor], poses, layouts)) throw new IllegalStateException("draw failed");
            if ((draws[0] & (ACTORS - 1)) == 0) buffer.end().release();
        };
        Stage lookup = () -> sink += layouts.layout(player) == null ? 0 : 1;
        if (args.length > 0 && args[0].equals("passes")) {
            var pass = new CpuSkinning.ArmorPass(layouts);
            for (boolean hidden : new boolean[]{false, true}) {
                for (String name : new String[]{"hat", "jacket", "leftSleeve", "rightSleeve", "leftPants", "rightPants"}) {
                    player.getPart(name).setHidden(hidden);
                }
                run(hidden ? "base_trim_subset" : "base_trim_full", () -> {
                    if (!buffer.building()) buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
                    int actor = draws[0]++ % ACTORS;
                    OpenMatrix4f[] poses = actors[actor].getPoseMatrices();
                    poses[moving].m30 = (draws[0] / ACTORS & 7) * 0.015625F;
                    pass.begin(player);
                    for (int layer = 0; layer < 2; layer++) {
                        if (!CpuSkinning.drawArmor(player, views[actor], buffer, Mesh.DrawingFunction.NEW_ENTITY,
                                0xF000F0 - layer, 1, 1, 1, 1, layer, actors[actor], poses, pass)) throw new AssertionError();
                    }
                    if (draws[0] % ACTORS == 0) buffer.end().release();
                });
            }
            return;
        }
        boolean validation = args.length > 0 && args[0].equals("validation");
        if (validation) {
            run("layout_lookup_matches", lookup);
            run("compiled_changing_pose", full);
        }
        if (validation || args.length > 0 && args[0].equals("layers")) {
            for (String part : new String[]{"hat", "jacket", "leftSleeve", "rightSleeve", "leftPants", "rightPants"}) {
                player.getPart(part).setHidden(true);
            }
            run("compiled_base_layer", full);
            return;
        }
        if (args.length > 0 && args[0].equals("profile")) {
            long end = System.nanoTime() + 12_000_000_000L;
            while (System.nanoTime() < end) full.run();
            return;
        }
        if (args.length > 0 && args[0].equals("idle")) {
            for (int frames : new int[]{3, 4, 5, 6, 8}) {
                for (boolean retain : new boolean[]{false, true}) {
                    draws[0] = 0;
                    run((retain ? "retained_" : "compiled_") + frames + "_frames", () -> {
                        if (!buffer.building()) buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
                        int actor = draws[0] % ACTORS, frame = draws[0]++ / ACTORS;
                        var poses = actors[actor].getPoseMatrices();
                        poses[moving].m30 = (frame / frames & 7) * 0.015625F;
                        boolean drawn = retain && frame % frames != 0
                                ? CpuSkinning.draw(player, views[actor], buffer, Mesh.DrawingFunction.NEW_ENTITY,
                                        0xF000F0, 1, 1, 1, 1, 0, actors[actor], poses, layouts, actor)
                                : CpuSkinning.drawCompiled(player, views[actor], buffer, Mesh.DrawingFunction.NEW_ENTITY,
                                        0xF000F0, 1, 1, 1, 1, 0, actors[actor], poses, layouts);
                        if (!drawn) throw new AssertionError("idle draw");
                        if (draws[0] % ACTORS == 0) buffer.end().release();
                    });
                }
            }
            return;
        }
        run("layout_lookup_matches", lookup);
        // Stage kernels on the same layout.
        java.util.Random random = new java.util.Random(3);
        org.joml.Matrix4f view = new org.joml.Matrix4f().translate(1, 2, -5).rotateY(0.4F);
        org.joml.Matrix3f normalMatrix = new org.joml.Matrix3f(view);
        OpenMatrix4f[] model = OpenMatrix4f.allocateMatrixArray(64);
        for (OpenMatrix4f m : model) {
            m.m00 = 1; m.m11 = 1; m.m22 = 1; m.m33 = 1;
            m.m30 = random.nextFloat(); m.m31 = random.nextFloat(); m.m32 = random.nextFloat();
        }
        float[] vertices = new float[layout.samples.length * 6];
        SkinKernel kernel = layout.kernel();
        System.out.println(kernel.describe());
        run("kernel_identical_pose", () -> kernel.deform(model, view, normalMatrix, vertices, null, layout.samples.length));
        run("kernel_changing_pose", () -> {
            model[moving].m30 = -model[moving].m30;
            if (kernel.deform(model, view, normalMatrix, vertices, null, layout.samples.length)) throw new AssertionError();
        });
        int corners = 0;
        for (RetainedGeometry.Part part : layout.parts) corners += part.sampleIds().length;
        final int total = corners;
        BulkVertices bulk = new BulkVertices();
        int[] packedNormals = new int[layout.samples.length];
        float[] uv = player.uvs();
        run("pack_corners", () -> {
            var out = bulk.begin(total);
            int end = 0;
            for (RetainedGeometry.Part part : layout.parts) {
                end = BulkVertices.pack(out, end, part.sampleIds(), part.uvOffsets(), vertices, packedNormals, uv, -1, 0xF000F0, 0);
            }
            sink += end;
        });
        System.out.println("corners=" + total);
        run("compiled_64_matching_poses", full);
        run("compiled_changing_pose", () -> {
            actors[draws[0] % ACTORS].getPoseMatrices()[moving].m31 = (draws[0] & 63) / 64F;
            full.run();
        });
        run("compiled_all_joints_changing", () -> {
            for (OpenMatrix4f m : actors[draws[0] % ACTORS].getPoseMatrices()) m.m31 = (draws[0] & 63) / 64F;
            full.run();
        });
        Vector3f[][] frames = new Vector3f[64][total / 3];
        for (int frame = 0; frame < frames.length; frame++) {
            model[moving].m30 = frame / 512F;
            kernel.deform(model, view, normalMatrix, vertices, null, layout.samples.length);
            int face = 0;
            for (var part : layout.parts) {
                int[] ids = part.sampleIds();
                for (int j = 0; j < ids.length; j += 3) {
                    int a = ids[j] * 6, b = ids[j + 1] * 6, d = ids[j + 2] * 6;
                    frames[frame][face++] = TriangleCenter.sortingPoint(vertices[a], vertices[a+1], vertices[a+2],
                            vertices[b], vertices[b+1], vertices[b+2], vertices[d], vertices[d+1], vertices[d+2]);
                }
            }
        }
        for (var sorting : new VertexSorting[]{VertexSorting.DISTANCE_TO_ORIGIN, new TriangleOrder()}) {
            int[] frame = {0};
            run(sorting instanceof TriangleOrder ? "triangle_reuse" : "triangle_stock",
                    () -> sink += sorting.sort(frames[frame[0]++ & 63])[0]);
        }
    }

    interface Stage { void run() throws Throwable; }

    private static void run(String name, Stage stage) throws Throwable {
        for (int i = 0; i < 60_000; i++) stage.run();
        double[] samples = new double[9];
        for (int s = 0; s < samples.length; s++) {
            int n = 20_000;
            long t = System.nanoTime();
            for (int i = 0; i < n; i++) stage.run();
            samples[s] = (System.nanoTime() - t) / (double) n;
        }
        java.util.Arrays.sort(samples);
        System.out.printf("%s,%.1f ns%n", name, samples[samples.length / 2]);
    }

    static JsonAssetLoader model(String model) throws IOException {
        var id = ResourceLocation.fromNamespaceAndPath("epicfight", "animmodels/" + model + ".json");
        try (var input = Objects.requireNonNull(BodyStageBenchmark.class.getResourceAsStream(
                "/assets/" + id.getNamespace() + "/" + id.getPath()), model)) {
            return new JsonAssetLoader(input, id);
        }
    }
}
