package com.flopper.mediacraft.mixin;

import com.flopper.mediacraft.registry.ModItems;
import com.flopper.mediacraft.registry.ModVillagers;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

/**
 * Populates custom merchant offers for Media Technician and Mayor villagers safely using direct
 * field access instead of AbstractVillager.getOffers() (which would recurse).
 */
@Mixin(Villager.class)
public abstract class VillagerMixin {

    @Inject(method = "updateTrades", at = @At("HEAD"), cancellable = true)
    private void mediacraft$populateCustomTrades(ServerLevel level, CallbackInfo ci) {
        Villager self = (Villager) (Object) this;
        var profession = self.getVillagerData().profession();
        boolean isMayor = profession.is(ModVillagers.MAYOR_KEY);
        boolean isTech = profession.is(ModVillagers.TECHNICIAN_KEY);
        if (!isMayor && !isTech) {
            return;
        }

        AbstractVillagerAccessor accessor = (AbstractVillagerAccessor) self;
        MerchantOffers offers = accessor.mediacraft$getOffersField();
        if (offers == null) {
            offers = new MerchantOffers();
            accessor.mediacraft$setOffersField(offers);
        }

        int villLevel = self.getVillagerData().level();
        if (isMayor) {
            if (offers.isEmpty()) {
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 12), Optional.empty(), new ItemStack(ModItems.PREMISES_PERMIT), 16, 8, 0.05F));
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 16), Optional.empty(), new ItemStack(ModItems.CONSTRUCTION_PERMIT), 16, 10, 0.05F));
            }
            if (villLevel >= 2 && offers.size() < 4) {
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 2), Optional.empty(), new ItemStack(ModItems.WIRE, 8), 16, 5, 0.05F));
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 8), Optional.empty(), new ItemStack(ModItems.SECURITY_CAMERA, 1), 8, 10, 0.05F));
            }
            ci.cancel();
        } else {
            if (villLevel <= 1 && offers.isEmpty()) {
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 2), Optional.empty(), new ItemStack(ModItems.WIRE, 8), 24, 2, 0.05F));
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 4), Optional.empty(), new ItemStack(ModItems.FLASH_DRIVE), 12, 3, 0.05F));
                offers.add(new MerchantOffer(new ItemCost(Items.COPPER_INGOT, 12), Optional.empty(), new ItemStack(Items.EMERALD, 2), 16, 2, 0.05F));
            } else if (villLevel == 2 && offers.size() < 6) {
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 5), Optional.empty(), new ItemStack(ModItems.VIDEO_MODULE_COPPER), 12, 6, 0.05F));
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 5), Optional.empty(), new ItemStack(ModItems.INTERNET_MODULE_COPPER), 12, 6, 0.05F));
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 6), Optional.empty(), new ItemStack(ModItems.HARD_DRIVE_COPPER), 8, 8, 0.05F));
            } else if (villLevel == 3 && offers.size() < 9) {
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 8), Optional.empty(), new ItemStack(ModItems.MONITOR), 8, 10, 0.05F));
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 9), Optional.empty(), new ItemStack(ModItems.SECURITY_CAMERA), 8, 10, 0.05F));
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 10), Optional.empty(), new ItemStack(ModItems.WIRELESS_ACCESS_POINT), 8, 12, 0.05F));
            } else if (villLevel >= 4 && offers.size() < 12) {
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 14), Optional.empty(), new ItemStack(ModItems.VIDEO_CAMERA), 6, 15, 0.05F));
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 18), Optional.empty(), new ItemStack(ModItems.SERVER), 4, 20, 0.05F));
                offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 12), Optional.empty(), new ItemStack(ModItems.HARD_DRIVE_IRON), 6, 15, 0.05F));
            }
            ci.cancel();
        }
    }
}
