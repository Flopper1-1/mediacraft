package com.flopper.mediacraft.item;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.function.Consumer;

/**
 * Official Mayor-issued Village Permits:
 * - PREMISES: authorizes entry into Villager Apartment Rooms & Datacenters without Trespassing.
 * - CONSTRUCTION: authorizes placing & breaking blocks in Advanced Villages without Vandalism.
 */
public class PermitItem extends Item {
	public enum PermitType {
		PREMISES("Authorizes entry into Villager apartment rooms & Datacenters."),
		CONSTRUCTION("Authorizes construction and demolition inside Advanced Villages.");

		private final String description;

		PermitType(String description) {
			this.description = description;
		}
	}

	private final PermitType permitType;

	public PermitItem(Properties properties, PermitType permitType) {
		super(properties);
		this.permitType = permitType;
	}

	public PermitType getPermitType() {
		return permitType;
	}

	public static boolean hasPremisesPermit(Player player) {
		return hasPermit(player, PermitType.PREMISES);
	}

	public static boolean hasConstructionPermit(Player player) {
		return hasPermit(player, PermitType.CONSTRUCTION);
	}

	private static boolean hasPermit(Player player, PermitType type) {
		if (player == null) return false;
		if (player.isCreative() || player.hasEffect(MobEffects.HERO_OF_THE_VILLAGE)) return true;
		Inventory inv = player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack s = inv.getItem(i);
			if (s.getItem() instanceof PermitItem p && p.getPermitType() == type) {
				return true;
			}
		}
		return false;
	}

	@Override
	public void appendHoverText(
			ItemStack stack,
			TooltipContext context,
			TooltipDisplay display,
			Consumer<Component> tooltip,
			TooltipFlag flag
	) {
		tooltip.accept(Component.literal("Issued by: Village Mayor").withStyle(ChatFormatting.GOLD));
		tooltip.accept(Component.literal(permitType.description).withStyle(ChatFormatting.GREEN));
	}
}
