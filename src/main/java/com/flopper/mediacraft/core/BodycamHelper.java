package com.flopper.mediacraft.core;

import com.flopper.mediacraft.item.HeadphonesItem;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.equipment.Equippable;

/**
 * Checks whether an entity is wearing a Bodycam armor trim (Helmet or Chestplate only) or Headphones.
 */
public final class BodycamHelper {
	private static final EquipmentSlot[] BODYCAM_SLOTS = {
			EquipmentSlot.HEAD, EquipmentSlot.CHEST
	};

	private BodycamHelper() {
	}

	public static boolean isValidBodycamArmor(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return false;
		}
		Equippable eq = stack.get(DataComponents.EQUIPPABLE);
		return eq != null && (eq.slot() == EquipmentSlot.HEAD || eq.slot() == EquipmentSlot.CHEST);
	}

	public static boolean hasBodycamEquipped(LivingEntity entity) {
		if (entity == null) {
			return false;
		}
		for (EquipmentSlot slot : BODYCAM_SLOTS) {
			ItemStack stack = entity.getItemBySlot(slot);
			if (!stack.isEmpty() && Boolean.TRUE.equals(stack.get(ModDataComponents.BODYCAM_ATTACHED))) {
				return true;
			}
		}
		return false;
	}

	public static boolean hasHeadphonesEquipped(LivingEntity entity) {
		if (entity == null) {
			return false;
		}
		ItemStack head = entity.getItemBySlot(EquipmentSlot.HEAD);
		return !head.isEmpty() && head.getItem() instanceof HeadphonesItem;
	}
}
