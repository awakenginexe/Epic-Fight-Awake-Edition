// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight;

import dev.awake.epicfight.client.ClientLifecycle;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;

@Mod(AwakeEdition.ID)
public final class AwakeEdition {
    public static final String ID = "epicfight_awake";

    public AwakeEdition() {
        AwakeConfig config = AwakeConfig.INSTANCE;
        AwakeConfig.LOGGER.info("Awake Edition profile={}, joint math={}, collision math={}",
                config.profile, config.jointMath, config.collisionMath);
        if (FMLEnvironment.dist == Dist.CLIENT) ClientInit.register();
    }

    private static final class ClientInit {
        static void register() {
            ClientLifecycle.register();
        }
    }
}
