// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import yesman.epicfight.api.collider.OBBCollider;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.lang.reflect.Method;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class BoxProjectionTest {
    @Test
    void matchesUpstreamPerAxisForRealBoxesAndAsymmetricAxes() throws Exception {
        Method original = OBBCollider.class.getDeclaredMethod("checkSeparateAxisOverlap", Vec3.class,
                Vec3.class, OBBCollider.class, OBBCollider.class);
        original.setAccessible(true);
        Random random = new Random(283);
        for (int i = 0; i < 8000; i++) {
            TestBox weapon = new TestBox(random.nextDouble(), random.nextDouble(), random.nextDouble());
            weapon.transform(AnimationMathTest.matrix(random));
            double x = (random.nextDouble() - 0.4) * (i < 4000 ? 8 : 60_000_000);
            TestBox target = new TestBox(new AABB(x, -2, -1, x + 1, 0.65, 2.8));
            Vec3 offset = target.center().subtract(weapon.center());
            for (Vec3 axis : weapon.normals()) {
                assertEquals(original.invoke(null, axis, offset, weapon, target),
                        BoxProjection.overlaps(axis, offset, weapon.vertices(), target.vertices()));
            }
            for (Vec3 axis : target.normals()) {
                assertEquals(original.invoke(null, axis, offset, weapon, target),
                        BoxProjection.overlaps(axis, offset, weapon.vertices(), target.vertices()));
            }
        }
    }

    @Test
    void contactRemainsStrictAndMalformedProjectionsDeferToUpstream() {
        Vec3 axis = new Vec3(1, 0, 0);
        Vec3[] edge = {new Vec3(-1, -1, 0), new Vec3(1, 1, 0)};
        assertEquals(Boolean.FALSE, BoxProjection.overlaps(axis, new Vec3(2, 0, 0), edge, edge));
        assertEquals(Boolean.TRUE, BoxProjection.overlaps(axis, new Vec3(Math.nextDown(2.0), 0, 0), edge, edge));
        assertEquals(Boolean.FALSE, BoxProjection.overlaps(Vec3.ZERO, Vec3.ZERO, edge, edge));
        assertNull(BoxProjection.overlaps(axis, Vec3.ZERO, new Vec3[]{new Vec3(Double.NaN, 0, 0)}, edge));
    }

    @Test
    void scalarCandidateMatchesAllStockAxesAtContactAndAcrossSweeps() {
        Random random = new Random(803);
        for (int i = 0; i < 12_000; i++) {
            TestBox weapon = new TestBox(random.nextDouble() * 2, random.nextDouble(), random.nextDouble() * 3);
            weapon.transform(AnimationMathTest.matrix(random));
            double x = (random.nextDouble() - 0.6) * (i < 8000 ? 12 : 60_000_000);
            double y = (random.nextDouble() - 0.5) * 10;
            AABB bounds = new AABB(x, y, -1, x + i % 3, y + 1, 2.8);
            assertEquals(weapon.isCollide(new TestBox(bounds)),
                    BoxProjection.intersectsCandidate(weapon.center(), weapon.normals(), weapon.vertices(), bounds));
        }
        TestBox unit = new TestBox(1, 1, 1);
        unit.transform(new OpenMatrix4f());
        for (double x : new double[]{Math.nextDown(1.0), 1.0, Math.nextUp(1.0)}) {
            AABB bounds = new AABB(x, -1, -1, x + 1, 1, 1);
            assertEquals(unit.isCollide(new TestBox(bounds)),
                    BoxProjection.intersectsCandidate(unit.center(), unit.normals(), unit.vertices(), bounds));
        }
    }

    private static final class TestBox extends OBBCollider {
        TestBox(AABB bounds) { super(bounds); }
        TestBox(double x, double y, double z) { super(x, y, z, 0, 0, 0); }
        Vec3 center() { return worldCenter; }
        Vec3[] vertices() { return rotatedVertices; }
        Vec3[] normals() { return rotatedNormals; }
    }
}
