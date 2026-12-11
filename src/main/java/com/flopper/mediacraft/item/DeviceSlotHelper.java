package com.flopper.mediacraft.item;

import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

/**
 * Shared helper for reading/updating fixed inventory slots stored inside DataComponents.CONTAINER
 * as well as Server/Stream DeviceLinkData components on handheld devices.
 */
public final class DeviceSlotHelper {
	private DeviceSlotHelper() {
	}

	public static NonNullList<ItemStack> getSlots(ItemStack device, int slotCount) {
		NonNullList<ItemStack> slots = NonNullList.withSize(slotCount, ItemStack.EMPTY);
		ItemContainerContents contents = device.get(DataComponents.CONTAINER);
		if (contents != null) {
			contents.copyInto(slots);
		}
		return slots;
	}

	public static ItemStack getSlot(ItemStack device, int slotCount, int index) {
		return getSlots(device, slotCount).get(index);
	}

	public static void setSlot(ItemStack device, int slotCount, int index, ItemStack stack) {
		NonNullList<ItemStack> slots = getSlots(device, slotCount);
		slots.set(index, stack.copy());
		device.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(slots));
	}

	public static DeviceLinkData readLinkData(ItemStack device) {
		DeviceLinkData d = device.get(ModDataComponents.DEVICE_LINK_DATA);
		return d != null ? d : DeviceLinkData.createNew();
	}

	public static DeviceLinkData ensureDeviceId(ItemStack device) {
		DeviceLinkData d = device.get(ModDataComponents.DEVICE_LINK_DATA);
		if (d == null) {
			d = DeviceLinkData.createNew();
			device.set(ModDataComponents.DEVICE_LINK_DATA, d);
		} else if (!com.flopper.mediacraft.core.ManufacturerIdHelper.isValid(d.manufacturerId())) {
			d = d.ensureManufacturerId();
			device.set(ModDataComponents.DEVICE_LINK_DATA, d);
		}
		return d;
	}
}
