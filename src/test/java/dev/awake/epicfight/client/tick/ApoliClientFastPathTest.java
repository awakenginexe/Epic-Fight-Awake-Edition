// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import net.minecraftforge.eventbus.ListenerList;
import net.minecraftforge.eventbus.api.BusBuilder;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.IEventBus;
import org.junit.jupiter.api.Test;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class ApoliClientFastPathTest {
    public static class BaseTestEvent extends Event {
        private static final ListenerList LISTENER_LIST = new ListenerList();
        @Override public ListenerList getListenerList() { return LISTENER_LIST; }
        public static ListenerList getHandlerList() { return LISTENER_LIST; }
    }

    public static class ChildModifyTestEvent extends BaseTestEvent {
        private static final ListenerList LISTENER_LIST = new ListenerList(BaseTestEvent.getHandlerList());
        @Override public ListenerList getListenerList() { return LISTENER_LIST; }
        public static ListenerList getHandlerList() { return LISTENER_LIST; }
    }

    @Test
    void modifyFastPathRespectsAttributeModifyTransferAndLiveDynamicEventBusListeners() {
        IEventBus bus = BusBuilder.builder().build();
        ListenerList childListeners = ChildModifyTestEvent.getHandlerList();

        // 0 matching powers, 0 ATTRIBUTE_MODIFY_TRANSFER powers, 0 listeners, client render thread -> CAN skip!
        assertTrue(ApoliClientFastPath.canSkipModifyDecision(true, false, false, bus, childListeners));

        // Server / non-render thread -> NEVER skips!
        assertFalse(ApoliClientFastPath.canSkipModifyDecision(false, false, false, bus, childListeners));

        // Has matching power -> MUST NOT skip!
        assertFalse(ApoliClientFastPath.canSkipModifyDecision(true, true, false, bus, childListeners));

        // Has ATTRIBUTE_MODIFY_TRANSFER power (even with 0 matching powerType powers!) -> MUST NOT skip!
        assertFalse(ApoliClientFastPath.canSkipModifyDecision(true, false, true, bus, childListeners));

        // Dynamically register a listener on ChildModifyTestEvent -> IMMEDIATELY stops skipping!
        Consumer<ChildModifyTestEvent> directListener = event -> {};
        bus.addListener(directListener);
        assertFalse(ApoliClientFastPath.canSkipModifyDecision(true, false, false, bus, childListeners));

        // Unregister listener -> IMMEDIATELY resumes skipping!
        bus.unregister(directListener);
        assertTrue(ApoliClientFastPath.canSkipModifyDecision(true, false, false, bus, childListeners));

        // Dynamically register a superclass listener on BaseTestEvent -> propagates into ChildModifyTestEvent!
        Consumer<BaseTestEvent> superListener = event -> {};
        bus.addListener(superListener);
        assertFalse(ApoliClientFastPath.canSkipModifyDecision(true, false, false, bus, childListeners));
        bus.unregister(superListener);
        assertTrue(ApoliClientFastPath.canSkipModifyDecision(true, false, false, bus, childListeners));
    }

    @Test
    void exactMethodHandlesInvokeSyntheticApoliSignaturesWithoutBoxingOrCastErrors() throws Throwable {
        class BaseEntity {}
        class SubPlayer extends BaseEntity {}
        class FakePower {
            private final String factory = "inv";
            boolean isActive(BaseEntity e) { return e != null; }
            String getFactory() { return factory; }
        }
        class FakeFactory {
            int getSize(FakePower p, BaseEntity e) { return 9; }
        }

        MethodHandle mhActive = TickGuards.unreflectExact(
                FakePower.class.getDeclaredMethod("isActive", BaseEntity.class),
                MethodType.methodType(boolean.class, Object.class, BaseEntity.class));
        MethodHandle mhFactory = TickGuards.unreflectExact(
                FakePower.class.getDeclaredMethod("getFactory"),
                MethodType.methodType(Object.class, Object.class));
        MethodHandle mhSize = TickGuards.unreflectExact(
                FakeFactory.class.getDeclaredMethod("getSize", FakePower.class, BaseEntity.class),
                MethodType.methodType(int.class, Object.class, Object.class, BaseEntity.class));

        assertNotNull(mhActive);
        assertNotNull(mhFactory);
        assertNotNull(mhSize);

        Object power = new FakePower();
        Object factory = new FakeFactory();
        SubPlayer player = new SubPlayer();

        assertTrue((boolean) mhActive.invokeExact(power, (BaseEntity) player));
        Object factoryVal = mhFactory.invokeExact(power);
        assertEquals("inv", factoryVal);
        assertEquals(9, (int) mhSize.invokeExact(factory, power, (BaseEntity) player));
    }
}
