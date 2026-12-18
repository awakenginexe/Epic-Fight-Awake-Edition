// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import yesman.epicfight.gameasset.Animations;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.entitypatch.mob.ZombiePatch;

@GameTestHolder(AwakeEdition.ID)
@PrefixGameTestTemplate(false)
public final class CombatGameTests {
    private CombatGameTests() {}

    @GameTest(template = "arena", timeoutTicks = 100)
    public static void zombieAttackDamagesOnlyTheTargetInRange(GameTestHelper helper) {
        checkAttack(helper, false);
    }

    @GameTest(template = "arena", timeoutTicks = 100)
    public static void colliderReturnHookCanVetoEveryContact(GameTestHelper helper) {
        checkAttack(helper, true);
    }

    private static void checkAttack(GameTestHelper helper, boolean veto) {
        Zombie attacker = helper.spawn(EntityType.ZOMBIE, new BlockPos(2, 1, 2));
        Cow target = helper.spawn(EntityType.COW, new BlockPos(2, 1, 3));
        Cow distant = helper.spawn(EntityType.COW, new BlockPos(6, 1, 7));
        attacker.setNoAi(true);
        target.setNoAi(true);
        distant.setNoAi(true);
        if (veto) target.addTag("awake_test_veto");
        attacker.setYRot(0);
        attacker.setYBodyRot(0);
        attacker.setYHeadRot(0);
        attacker.setTarget(target);
        ZombiePatch<?> patch = EpicFightCapabilities.getEntityPatch(attacker, ZombiePatch.class);
        helper.assertTrue(patch != null, "Epic Fight did not attach a zombie patch");

        var sequence = helper.startSequence().thenIdle(2).thenExecute(() -> {
            helper.assertTrue(target.getHealth() == target.getMaxHealth(), "Damage before the animation started");
            patch.playAnimationSynchronized(Animations.ZOMBIE_ATTACK1, 0);
        }).thenIdle(2).thenExecute(() -> {
            helper.assertTrue(target.getHealth() == target.getMaxHealth(), "Damage during the attack windup");
        });
        if (veto) {
            sequence.thenIdle(20).thenExecute(() -> {
                helper.assertTrue(target.getTags().contains("awake_test_contact"), "The OBB return hook saw no contact");
                helper.assertTrue(target.getHealth() == target.getMaxHealth(), "The sweep ignored a vetoed collision");
            }).thenSucceed();
            return;
        }
        sequence.thenWaitUntil(() -> {
            helper.assertTrue(target.getHealth() < target.getMaxHealth(), "The in-range target was never hit");
        }).thenExecute(() -> {
            helper.assertTrue(helper.getTick() == 11, "The first hit moved from tick 11");
            helper.assertTrue(target.getHealth() == 7.0F, "The in-range target did not take three damage");
            helper.assertTrue(distant.getHealth() == distant.getMaxHealth(), "The attack hit the out-of-range target");
            AwakeConfig.LOGGER.info("Combat probe first damage: testTick={}, health={}, distantHealth={}",
                    helper.getTick(), target.getHealth(), distant.getHealth());
        }).thenSucceed();
    }
}
