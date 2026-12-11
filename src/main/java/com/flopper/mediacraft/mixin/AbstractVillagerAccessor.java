package com.flopper.mediacraft.mixin;

import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.item.trading.MerchantOffers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Direct field accessor for AbstractVillager.offers so custom Villager professions can initialize
 * and populate MerchantOffers inside updateTrades() without recursively calling getOffers().
 */
@Mixin(AbstractVillager.class)
public interface AbstractVillagerAccessor {
    @Accessor("offers")
    MerchantOffers mediacraft$getOffersField();

    @Accessor("offers")
    void mediacraft$setOffersField(MerchantOffers offers);
}
