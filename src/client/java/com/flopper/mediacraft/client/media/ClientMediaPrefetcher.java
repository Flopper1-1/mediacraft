package com.flopper.mediacraft.client.media;

import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.entity.PhotoFrameEntity;
import com.flopper.mediacraft.item.CustomMusicDiscItem;
import com.flopper.mediacraft.item.FlashDriveItem;
import com.flopper.mediacraft.item.PortableMusicPlayerItem;
import com.flopper.mediacraft.item.PrintedPhotoItem;
import com.flopper.mediacraft.item.VideoCameraItem;
import com.flopper.mediacraft.media.McavContainer;
import com.flopper.mediacraft.media.MediaStorageManager;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Background media prefetcher ticked every 20 client ticks even when NO GUI screen is open.
 * Automatically downloads missing photos, custom audio disks, and Flash Drive videos so
 * opening any camera/player or looking at a monitor/wall photo displays immediately.
 */
public final class ClientMediaPrefetcher {
	private static final Map<UUID, McavContainer.VideoHeader> HEADER_CACHE = new ConcurrentHashMap<>();
	private static int tickCounter = 0;

	private ClientMediaPrefetcher() {
	}

	public static void tick() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null) {
			return;
		}
		if (++tickCounter < 20) {
			return;
		}
		tickCounter = 0;

		// 1. Scan player inventory (including discs inside PortableMusicPlayer & drives inside VideoCamera)
		Inventory inv = mc.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			inspectItemStack(inv.getItem(i));
		}

		// 2. Scan nearby wall PhotoFrameEntities
		AABB box = mc.player.getBoundingBox().inflate(32.0);
		for (PhotoFrameEntity frame : mc.level.getEntitiesOfClass(PhotoFrameEntity.class, box)) {
			frame.getPhotoData().ifPresent(data -> ClientMediaCache.getOrRequestPhotoTexture(data.mediaId()));
		}

		// 3. Scan loaded MonitorBlockEntities for inserted Flash Drives
		for (MonitorBlockEntity mbe : MonitorBlockEntity.getLoadedMonitors()) {
			if (mbe.getLevel() == mc.level && !mbe.getInsertedFlashDrive().isEmpty()) {
				inspectItemStack(mbe.getInsertedFlashDrive());
			}
		}
	}

	private static void inspectItemStack(ItemStack stack) {
		if (stack.isEmpty()) return;

		if (stack.getItem() instanceof CustomMusicDiscItem) {
			CustomMusicDiscItem.getData(stack).mediaId()
					.ifPresent(id -> ClientMediaCache.requestIfMissing(MediaStorageManager.TYPE_AUDIO, id));
		} else if (stack.getItem() instanceof FlashDriveItem) {
			FlashDriveItem.getData(stack).mediaId().ifPresent(id -> {
				ClientMediaCache.requestIfMissing(MediaStorageManager.TYPE_VIDEO, id);
				warmHeaderIfPresent(id);
			});
		} else if (stack.getItem() instanceof PrintedPhotoItem) {
			var opt = PrintedPhotoItem.getData(stack);
			opt.ifPresent(d -> ClientMediaCache.getOrRequestPhotoTexture(d.mediaId()));
		} else if (stack.getItem() instanceof PortableMusicPlayerItem) {
			ItemStack disc = PortableMusicPlayerItem.getInsertedDisc(stack);
			if (!disc.isEmpty()) inspectItemStack(disc);
		} else if (stack.getItem() instanceof VideoCameraItem) {
			ItemStack drive = VideoCameraItem.getFlashDrive(stack);
			if (!drive.isEmpty()) inspectItemStack(drive);
		}
	}

	public static void warmHeaderIfPresent(UUID mediaId) {
		if (HEADER_CACHE.containsKey(mediaId)) {
			return;
		}
		Path p = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_VIDEO, mediaId);
		if (!Files.isRegularFile(p)) {
			return;
		}
		try (var r = McavContainer.McavReader.open(p)) {
			HEADER_CACHE.put(mediaId, r.getHeader());
		} catch (Exception ignored) {
		}
	}

	public static void clear() {
		HEADER_CACHE.clear();
		tickCounter = 0;
	}
}
