// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.compat;

import dev.awake.epicfight.AwakeConfig;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Prepends the render-thread slot guard directly to Better Combat's merged
 * {@code getEquippedStack_Pre} handler without altering {@code Player.getItemBySlot}.
 */
public final class BetterCombatEquipmentPatcher {
    static final String ANCHOR_MIXIN = "dev.awake.epicfight.mixin.client.compat.BetterCombatEquipmentMixin";
    static final String PLAYER_CLASS = "net.minecraft.world.entity.player.Player";
    static final String PLAYER_INTERNAL = "net/minecraft/world/entity/player/Player";
    static final String BETTER_COMBAT_MIXIN = "net.bettercombat.mixin.PlayerEntityMixin";
    static final String HANDLER_SUFFIX = "$bettercombat$getEquippedStack_Pre";
    static final String HANDLER_DESC =
            "(Lnet/minecraft/world/entity/EquipmentSlot;Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)V";
    static final String SLOT_METHOD_DESC =
            "(Lnet/minecraft/world/entity/EquipmentSlot;)Lnet/minecraft/world/item/ItemStack;";
    private static final String MIXIN_MERGED_DESC =
            "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";
    private static final String ACCESSOR_INTERNAL = "net/bettercombat/mixin/PlayerEntityAccessor";
    private static final String INVENTORY_INTERNAL = "net/minecraft/world/entity/player/Inventory";
    private static final String NON_NULL_LIST_INTERNAL = "net/minecraft/core/NonNullList";
    private static final String ITEM_STACK_INTERNAL = "net/minecraft/world/item/ItemStack";
    private static final String EQUIPMENT_SLOT_INTERNAL = "net/minecraft/world/entity/EquipmentSlot";
    private static final String WEAPON_REGISTRY_INTERNAL = "net/bettercombat/logic/WeaponRegistry";
    private static final String WEAPON_ATTRIBUTES_INTERNAL = "net/bettercombat/api/WeaponAttributes";
    private static final String CIR_INTERNAL =
            "org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable";
    private static final String GUARD_OWNER = "dev/awake/epicfight/client/compat/BetterCombatEquipment";
    private static final String GUARD_DESC =
            "(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/EquipmentSlot;Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)Z";

    private static volatile boolean patched;
    private static volatile Set<String> slotHookMixins;

    private BetterCombatEquipmentPatcher() {}

    record Result(boolean patched, Set<String> slotHookMixins) {}

    public static void postApply(String targetClassName, ClassNode targetClass, String mixinClassName) {
        if (!ANCHOR_MIXIN.equals(mixinClassName) || !PLAYER_CLASS.equals(targetClassName)) return;
        Result result = patch(targetClass);
        patched = result.patched;
        slotHookMixins = result.slotHookMixins;
        if (result.patched) {
            AwakeConfig.LOGGER.info("Patched Better Combat getEquippedStack_Pre entry guard (slotHooks={})",
                    result.slotHookMixins != null ? result.slotHookMixins.size() : "unknown");
        }
    }

    static boolean isPatched() {
        return patched;
    }

    static Set<String> slotHookMixins() {
        return slotHookMixins;
    }

    static Result patch(ClassNode targetClass) {
        if (targetClass == null || targetClass.methods == null) return new Result(false, null);
        Set<String> slotHooks = inspectSlotHooks(targetClass);
        MethodNode handler = findBetterCombatHandler(targetClass);
        if (handler == null || !matchesFingerprint(handler)) {
            return new Result(false, slotHooks);
        }
        prependGuard(handler);
        return new Result(true, slotHooks);
    }

    static MethodNode findBetterCombatHandler(ClassNode targetClass) {
        MethodNode found = null;
        for (MethodNode method : targetClass.methods) {
            if ((method.access & Opcodes.ACC_STATIC) != 0) continue;
            if (!HANDLER_DESC.equals(method.desc)) continue;
            if (!method.name.startsWith("handler$") || !method.name.endsWith(HANDLER_SUFFIX)) continue;
            if (!BETTER_COMBAT_MIXIN.equals(mergedMixin(method))) continue;
            if (found != null) return null;
            found = method;
        }
        return found;
    }

    /**
     * Inspects {@code Player.getItemBySlot} read-only and returns the exact set of foreign mixin classes
     * invoked from it, or {@code null} if an overwrite or unrecognized call is present.
     */
    static Set<String> inspectSlotHooks(ClassNode targetClass) {
        MethodNode slotMethod = null;
        for (MethodNode method : targetClass.methods) {
            if ((method.access & Opcodes.ACC_STATIC) != 0) continue;
            if (!SLOT_METHOD_DESC.equals(method.desc)) continue;
            if ("m_6844_".equals(method.name) || "getItemBySlot".equals(method.name)) {
                if (slotMethod != null) return null;
                slotMethod = method;
            }
        }
        if (slotMethod == null || mergedMixin(slotMethod) != null) return null;

        Map<String, MethodNode> byKey = new HashMap<>(targetClass.methods.size() * 2);
        for (MethodNode method : targetClass.methods) {
            byKey.put(method.name + method.desc, method);
        }

        Set<String> hooks = new HashSet<>();
        for (AbstractInsnNode insn = slotMethod.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof InvokeDynamicInsnNode) return null;
            if (!(insn instanceof MethodInsnNode call)) continue;
            if (PLAYER_INTERNAL.equals(call.owner)) {
                MethodNode target = byKey.get(call.name + call.desc);
                if (target == null) return null;
                String mixin = mergedMixin(target);
                if (mixin == null) return null;
                if (!mixin.startsWith("dev.awake.epicfight.mixin.")) hooks.add(mixin);
                continue;
            }
            if (!isAllowedVanillaSlotCall(call)) return null;
        }
        return Set.copyOf(hooks);
    }

    private static boolean isAllowedVanillaSlotCall(MethodInsnNode call) {
        return switch (call.owner) {
            case INVENTORY_INTERNAL -> "m_36056_".equals(call.name) || "getSelected".equals(call.name);
            case NON_NULL_LIST_INTERNAL -> "get".equals(call.name);
            case EQUIPMENT_SLOT_INTERNAL -> "m_20743_".equals(call.name) || "getType".equals(call.name)
                    || "m_20749_".equals(call.name) || "getIndex".equals(call.name);
            case CIR_INTERNAL -> "<init>".equals(call.name)
                    || "isCancelled".equals(call.name)
                    || "getReturnValue".equals(call.name);
            default -> false;
        };
    }

    static String mergedMixin(MethodNode method) {
        String found = findMergedMixin(method.visibleAnnotations);
        return found != null ? found : findMergedMixin(method.invisibleAnnotations);
    }

    private static String findMergedMixin(List<AnnotationNode> annotations) {
        if (annotations == null) return null;
        for (AnnotationNode ann : annotations) {
            if (ann == null || !MIXIN_MERGED_DESC.equals(ann.desc) || ann.values == null) continue;
            for (int i = 0; i + 1 < ann.values.size(); i += 2) {
                if ("mixin".equals(ann.values.get(i)) && ann.values.get(i + 1) instanceof String name) {
                    return name;
                }
            }
        }
        return null;
    }

    /**
     * Verifies the exact 51-instruction (114-byte) opcode, operand, local-slot, and jump-target
     * fingerprint of Better Combat 1.9.0's {@code PlayerEntityMixin.getEquippedStack_Pre}.
     */
    static boolean matchesFingerprint(MethodNode method) {
        if (method == null || method.instructions == null) return false;
        if (method.tryCatchBlocks != null && !method.tryCatchBlocks.isEmpty()) return false;

        List<AbstractInsnNode> ops = new ArrayList<>(56);
        Map<LabelNode, Integer> labels = new HashMap<>();
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LabelNode label) {
                labels.put(label, ops.size());
            } else if (insn.getOpcode() >= 0) {
                ops.add(insn);
            }
        }
        if (ops.size() != 51) return false;

        return op(ops, 0, Opcodes.ICONST_0)
                && varOp(ops, 1, Opcodes.ISTORE, 3)
                && varOp(ops, 2, Opcodes.ALOAD, 0)
                && typeOp(ops, 3, Opcodes.CHECKCAST, ACCESSOR_INTERNAL)
                && callOp(ops, 4, Opcodes.INVOKEINTERFACE, ACCESSOR_INTERNAL, "getInventory",
                        "()Lnet/minecraft/world/entity/player/Inventory;", true)
                && callOpEither(ops, 5, Opcodes.INVOKEVIRTUAL, INVENTORY_INTERNAL, "m_36056_", "getSelected",
                        "()Lnet/minecraft/world/item/ItemStack;", false)
                && varOp(ops, 6, Opcodes.ASTORE, 4)
                && varOp(ops, 7, Opcodes.ALOAD, 4)
                && callOp(ops, 8, Opcodes.INVOKESTATIC, WEAPON_REGISTRY_INTERNAL, "getAttributes",
                        "(Lnet/minecraft/world/item/ItemStack;)Lnet/bettercombat/api/WeaponAttributes;", false)
                && varOp(ops, 9, Opcodes.ASTORE, 5)
                && varOp(ops, 10, Opcodes.ALOAD, 5)
                && jumpOp(ops, labels, 11, Opcodes.IFNULL, 17)
                && varOp(ops, 12, Opcodes.ALOAD, 5)
                && callOp(ops, 13, Opcodes.INVOKEVIRTUAL, WEAPON_ATTRIBUTES_INTERNAL, "isTwoHanded", "()Z", false)
                && jumpOp(ops, labels, 14, Opcodes.IFEQ, 17)
                && op(ops, 15, Opcodes.ICONST_1)
                && varOp(ops, 16, Opcodes.ISTORE, 3)
                && op(ops, 17, Opcodes.ICONST_0)
                && varOp(ops, 18, Opcodes.ISTORE, 6)
                && varOp(ops, 19, Opcodes.ALOAD, 0)
                && typeOp(ops, 20, Opcodes.CHECKCAST, ACCESSOR_INTERNAL)
                && callOp(ops, 21, Opcodes.INVOKEINTERFACE, ACCESSOR_INTERNAL, "getInventory",
                        "()Lnet/minecraft/world/entity/player/Inventory;", true)
                && fieldOpEither(ops, 22, Opcodes.GETFIELD, INVENTORY_INTERNAL, "f_35976_", "offhand",
                        "Lnet/minecraft/core/NonNullList;")
                && op(ops, 23, Opcodes.ICONST_0)
                && callOp(ops, 24, Opcodes.INVOKEVIRTUAL, NON_NULL_LIST_INTERNAL, "get",
                        "(I)Ljava/lang/Object;", false)
                && typeOp(ops, 25, Opcodes.CHECKCAST, ITEM_STACK_INTERNAL)
                && varOp(ops, 26, Opcodes.ASTORE, 7)
                && varOp(ops, 27, Opcodes.ALOAD, 7)
                && callOp(ops, 28, Opcodes.INVOKESTATIC, WEAPON_REGISTRY_INTERNAL, "getAttributes",
                        "(Lnet/minecraft/world/item/ItemStack;)Lnet/bettercombat/api/WeaponAttributes;", false)
                && varOp(ops, 29, Opcodes.ASTORE, 8)
                && varOp(ops, 30, Opcodes.ALOAD, 8)
                && jumpOp(ops, labels, 31, Opcodes.IFNULL, 37)
                && varOp(ops, 32, Opcodes.ALOAD, 8)
                && callOp(ops, 33, Opcodes.INVOKEVIRTUAL, WEAPON_ATTRIBUTES_INTERNAL, "isTwoHanded", "()Z", false)
                && jumpOp(ops, labels, 34, Opcodes.IFEQ, 37)
                && op(ops, 35, Opcodes.ICONST_1)
                && varOp(ops, 36, Opcodes.ISTORE, 6)
                && varOp(ops, 37, Opcodes.ALOAD, 1)
                && fieldOp(ops, 38, Opcodes.GETSTATIC, EQUIPMENT_SLOT_INTERNAL, "OFFHAND",
                        "Lnet/minecraft/world/entity/EquipmentSlot;")
                && jumpOp(ops, labels, 39, Opcodes.IF_ACMPNE, 50)
                && varOp(ops, 40, Opcodes.ILOAD, 3)
                && jumpOp(ops, labels, 41, Opcodes.IFNE, 44)
                && varOp(ops, 42, Opcodes.ILOAD, 6)
                && jumpOp(ops, labels, 43, Opcodes.IFEQ, 50)
                && varOp(ops, 44, Opcodes.ALOAD, 2)
                && fieldOpEither(ops, 45, Opcodes.GETSTATIC, ITEM_STACK_INTERNAL, "f_41583_", "EMPTY",
                        "Lnet/minecraft/world/item/ItemStack;")
                && callOp(ops, 46, Opcodes.INVOKEVIRTUAL, CIR_INTERNAL, "setReturnValue",
                        "(Ljava/lang/Object;)V", false)
                && varOp(ops, 47, Opcodes.ALOAD, 2)
                && callOp(ops, 48, Opcodes.INVOKEVIRTUAL, CIR_INTERNAL, "cancel", "()V", false)
                && op(ops, 49, Opcodes.RETURN)
                && op(ops, 50, Opcodes.RETURN);
    }

    private static void prependGuard(MethodNode method) {
        InsnList prefix = new InsnList();
        LabelNode origStart = new LabelNode();
        prefix.add(new VarInsnNode(Opcodes.ALOAD, 0));
        prefix.add(new VarInsnNode(Opcodes.ALOAD, 1));
        prefix.add(new VarInsnNode(Opcodes.ALOAD, 2));
        prefix.add(new MethodInsnNode(Opcodes.INVOKESTATIC, GUARD_OWNER, "handlePre", GUARD_DESC, false));
        prefix.add(new JumpInsnNode(Opcodes.IFEQ, origStart));
        prefix.add(new InsnNode(Opcodes.RETURN));
        prefix.add(origStart);
        prefix.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        AbstractInsnNode first = method.instructions.getFirst();
        if (first != null) method.instructions.insertBefore(first, prefix);
        else method.instructions.add(prefix);
        method.maxStack = Math.max(method.maxStack, 3);
    }

    private static boolean op(List<AbstractInsnNode> ops, int index, int opcode) {
        return ops.get(index).getOpcode() == opcode;
    }

    private static boolean varOp(List<AbstractInsnNode> ops, int index, int opcode, int var) {
        return ops.get(index) instanceof VarInsnNode node && node.getOpcode() == opcode && node.var == var;
    }

    private static boolean typeOp(List<AbstractInsnNode> ops, int index, int opcode, String desc) {
        return ops.get(index) instanceof TypeInsnNode node && node.getOpcode() == opcode && desc.equals(node.desc);
    }

    private static boolean callOp(List<AbstractInsnNode> ops, int index, int opcode, String owner, String name,
                                  String desc, boolean itf) {
        return ops.get(index) instanceof MethodInsnNode node
                && node.getOpcode() == opcode
                && node.itf == itf
                && owner.equals(node.owner)
                && name.equals(node.name)
                && desc.equals(node.desc);
    }

    private static boolean callOpEither(List<AbstractInsnNode> ops, int index, int opcode, String owner,
                                        String srgName, String mappedName, String desc, boolean itf) {
        return ops.get(index) instanceof MethodInsnNode node
                && node.getOpcode() == opcode
                && node.itf == itf
                && owner.equals(node.owner)
                && (srgName.equals(node.name) || mappedName.equals(node.name))
                && desc.equals(node.desc);
    }

    private static boolean fieldOp(List<AbstractInsnNode> ops, int index, int opcode, String owner, String name,
                                   String desc) {
        return ops.get(index) instanceof FieldInsnNode node
                && node.getOpcode() == opcode
                && owner.equals(node.owner)
                && name.equals(node.name)
                && desc.equals(node.desc);
    }

    private static boolean fieldOpEither(List<AbstractInsnNode> ops, int index, int opcode, String owner,
                                         String srgName, String mappedName, String desc) {
        return ops.get(index) instanceof FieldInsnNode node
                && node.getOpcode() == opcode
                && owner.equals(node.owner)
                && (srgName.equals(node.name) || mappedName.equals(node.name))
                && desc.equals(node.desc);
    }

    private static boolean jumpOp(List<AbstractInsnNode> ops, Map<LabelNode, Integer> labels, int index, int opcode,
                                  int expectedTarget) {
        if (!(ops.get(index) instanceof JumpInsnNode node) || node.getOpcode() != opcode) return false;
        Integer target = labels.get(node.label);
        return target != null && target == expectedTarget;
    }
}
