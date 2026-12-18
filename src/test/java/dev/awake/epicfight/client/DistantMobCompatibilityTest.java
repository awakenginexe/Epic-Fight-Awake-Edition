// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import net.minecraft.server.packs.resources.Resource;
import net.minecraftforge.eventbus.api.BusBuilder;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import yesman.epicfight.api.client.forgeevent.PrepareModelEvent;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class DistantMobCompatibilityTest {
    @Test
    void onlyListenersForTheOmittedEventOrItsParentsBlockTheTier() {
        var bus = BusBuilder.builder().build();
        int id = DistantMobCompatibility.busId(bus);
        assertTrue(DistantMobCompatibility.noPrepareModelListeners(id));
        bus.addListener(EventPriority.NORMAL, false, UnrelatedEvent.class, event -> {});
        assertTrue(DistantMobCompatibility.noPrepareModelListeners(id));
        bus.addListener(EventPriority.NORMAL, false, PrepareModelEvent.class, event -> {});
        assertFalse(DistantMobCompatibility.noPrepareModelListeners(id));
        var eventBus = BusBuilder.builder().build();
        eventBus.addListener(EventPriority.NORMAL, false, Event.class, event -> {});
        assertFalse(DistantMobCompatibility.noPrepareModelListeners(DistantMobCompatibility.busId(eventBus)));
        assertFalse(DistantMobCompatibility.noPrepareModelListeners(-1));
    }

    @Test
    void checksEffectiveAssetBytesIncludingSize(@TempDir Path dir) throws Exception {
        var packaged = Files.write(dir.resolve("stock.json"), new byte[]{1, 3, 5});
        assertTrue(DistantMobCompatibility.sameAsset(resource(1, 3, 5), packaged));
        assertFalse(DistantMobCompatibility.sameAsset(resource(1, 2, 5), packaged));
        assertFalse(DistantMobCompatibility.sameAsset(resource(1, 3, 5, 9), packaged));
        assertFalse(DistantMobCompatibility.sameAsset(null, packaged));
    }

    private static Resource resource(int... values) {
        byte[] bytes = new byte[values.length];
        for (int i = 0; i < values.length; i++) bytes[i] = (byte) values[i];
        return new Resource(null, () -> new ByteArrayInputStream(bytes));
    }

    public static class UnrelatedEvent extends Event {}
}
