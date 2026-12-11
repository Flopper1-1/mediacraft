package com.flopper.mediacraft.client.network;

import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import com.flopper.mediacraft.client.screen.LiveRefreshableScreen;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.item.DeviceSlotHelper;
import com.flopper.mediacraft.item.PhotoCameraItem;
import com.flopper.mediacraft.item.PortableMusicPlayerItem;
import com.flopper.mediacraft.item.VideoCameraItem;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.network.MediaNetworkState.CameraEntry;
import com.flopper.mediacraft.network.MediaNetworkState.ServerEntry;
import com.flopper.mediacraft.network.MediaNetworkState.StreamedModules;
import com.flopper.mediacraft.network.WirelessNetworkGraph;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Client-side mirror of MediaNetworkState updated by NetworkDirectoryS2CPayload.
 * Allows instant client UI checks for cross-dimensional cameras, Server module streaming,
 * WAP range extension, and handheld Video Camera live streaming.
 */
public final class ClientNetworkDirectory {
	private static final MediaNetworkState CLIENT_STATE = new MediaNetworkState();
	private static final AtomicLong SNAPSHOT_VERSION = new AtomicLong(0L);

	private ClientNetworkDirectory() {
	}

	public static long getSnapshotVersion() {
		return SNAPSHOT_VERSION.get();
	}

	public static void applySnapshot(String json) {
		CLIENT_STATE.loadFromSnapshotJson(json);
		SNAPSHOT_VERSION.incrementAndGet();
		notifyOpenScreen(null, null);
	}

	public static void notifyOpenScreen(@Nullable Boolean ok, @Nullable String message) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.gui != null && mc.gui.screen() instanceof LiveRefreshableScreen refreshable) {
			refreshable.onLiveNetworkUpdate(ok, message);
		}
	}

	public static void clear() {
		CLIENT_STATE.clearMemory();
		SNAPSHOT_VERSION.incrementAndGet();
	}

	public static List<ServerEntry> getServers() {
		return CLIENT_STATE.getAllServers();
	}

	public static ServerEntry getServer(UUID id) {
		return CLIENT_STATE.getServer(id);
	}

	public static List<CameraEntry> getAllCameras() {
		return CLIENT_STATE.getAllCameras();
	}

	public static StreamedModules resolveForHeldItem(ItemStack stack) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || stack.isEmpty()) {
			return StreamedModules.none("Unavailable");
		}
		DeviceLinkData link = VideoCameraItem.readLinkData(stack);
		if (link.linkedServerId().isEmpty()) {
			return StreamedModules.none("No Server");
		}
		return CLIENT_STATE.resolveStreamedModules(
				link.linkedServerId().get(),
				link.deviceId(),
				mc.player.blockPosition(),
				mc.level.dimension().identifier().toString()
		);
	}

	public static Optional<VideoQualityTier> resolveEffectiveVideoTier(ItemStack stack) {
		if (stack.getItem() instanceof VideoCameraItem) {
			Optional<VideoQualityTier> local = VideoCameraItem.getLocalVideoTier(stack);
			if (local.isPresent()) return local;
			return resolveForHeldItem(stack).videoTier();
		}
		if (stack.getItem() instanceof PhotoCameraItem) {
			Optional<VideoQualityTier> local = PhotoCameraItem.getLocalVideoTier(stack);
			if (local.isPresent()) return local;
			return resolveForHeldItem(stack).videoTier();
		}
		return Optional.empty();
	}

	public static Optional<AudioQualityTier> resolveEffectiveAudioTier(ItemStack stack) {
		if (stack.getItem() instanceof VideoCameraItem) {
			Optional<AudioQualityTier> local = VideoCameraItem.getLocalAudioTier(stack);
			if (local.isPresent()) return local;
			return resolveForHeldItem(stack).audioTier();
		}
		if (stack.getItem() instanceof PortableMusicPlayerItem) {
			Optional<AudioQualityTier> local = PortableMusicPlayerItem.getLocalWriterTier(stack);
			if (local.isPresent()) return local;
			return resolveForHeldItem(stack).audioTier();
		}
		return Optional.empty();
	}

	public static Optional<InternetQualityTier> resolveEffectiveInternetTier(ItemStack stack) {
		if (stack.getItem() instanceof VideoCameraItem) {
			Optional<InternetQualityTier> local = VideoCameraItem.getLocalInternetTier(stack);
			if (local.isPresent()) return local;
			return resolveForHeldItem(stack).internetTier();
		}
		return Optional.empty();
	}

	public static WirelessNetworkGraph.EffectiveConnection inspectHeldInternet(ItemStack stack) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null) {
			return WirelessNetworkGraph.EffectiveConnection.DISCONNECTED;
		}
		DeviceLinkData link = VideoCameraItem.readLinkData(stack);
		return CLIENT_STATE.inspectDeviceInternet(
				mc.player.blockPosition(),
				mc.level.dimension().identifier().toString(),
				VideoCameraItem.getLocalInternetTier(stack),
				link.linkedServerId(),
				link.deviceId()
		);
	}

	public static WirelessNetworkGraph.EffectiveConnection inspectServerCoverage(ServerEntry srv) {
		if (srv == null || srv.networkTier() == null) {
			return WirelessNetworkGraph.EffectiveConnection.DISCONNECTED;
		}
		return WirelessNetworkGraph.inspectCoverage(srv.pos(), srv.dimId, srv.networkTier(), CLIENT_STATE.getWapNodes());
	}

	public static WirelessNetworkGraph.EffectiveConnection inspectWapCoverage(BlockPos pos, String dimId, InternetQualityTier tier) {
		if (pos == null || dimId == null || tier == null) {
			return WirelessNetworkGraph.EffectiveConnection.DISCONNECTED;
		}
		return WirelessNetworkGraph.inspectCoverage(pos, dimId, tier, CLIENT_STATE.getWapNodes());
	}

	public static WirelessNetworkGraph.EffectiveConnection resolveMonitorConnection(
			MonitorBlockEntity mbe, BlockPos targetPos, String targetDimId
	) {
		if (mbe == null || mbe.getLevel() == null) {
			return WirelessNetworkGraph.EffectiveConnection.DISCONNECTED;
		}
		String monDim = mbe.getLevel().dimension().identifier().toString();
		Optional<UUID> srvId = mbe.getModuleSourceMode() == 2 ? Optional.empty() : mbe.getLinkedServerId();
		return CLIENT_STATE.canMonitorReachTarget(
				mbe.getControllerPos(),
				monDim,
				mbe.getLocalInternetTier(),
				srvId,
				mbe.getDeviceId(),
				targetPos,
				targetDimId
		);
	}

	public static WirelessNetworkGraph.EffectiveConnection inspectMonitorCoverage(MonitorBlockEntity mbe) {
		if (mbe == null || mbe.getLevel() == null) {
			return WirelessNetworkGraph.EffectiveConnection.DISCONNECTED;
		}
		String monDim = mbe.getLevel().dimension().identifier().toString();
		Optional<UUID> srvId = mbe.getModuleSourceMode() == 2 ? Optional.empty() : mbe.getLinkedServerId();
		return CLIENT_STATE.inspectDeviceInternet(
				mbe.getControllerPos(),
				monDim,
				mbe.getLocalInternetTier(),
				srvId,
				mbe.getDeviceId()
		);
	}

	public static boolean isServerAvailableForBlock(BlockPos pos, String dimId, UUID serverId) {
		ServerEntry srv = CLIENT_STATE.getServer(serverId);
		if (srv == null || !srv.powered || srv.networkTier() == null) return false;
		return WirelessNetworkGraph.resolveConnection(
				srv.pos(), srv.dimId, srv.networkTier(), pos, dimId, CLIENT_STATE.getWapNodes()
		).connected();
	}

	public static WirelessNetworkGraph.EffectiveConnection resolveServerReach(BlockPos targetPos, String targetDimId, ServerEntry srv) {
		if (srv == null || srv.networkTier() == null) {
			return WirelessNetworkGraph.EffectiveConnection.DISCONNECTED;
		}
		return WirelessNetworkGraph.resolveConnection(
				srv.pos(), srv.dimId, srv.networkTier(), targetPos, targetDimId, CLIENT_STATE.getWapNodes()
		);
	}

	public static StreamedModules resolveForSecurityCamera(SecurityCameraBlockEntity cam) {
		if (cam == null || cam.getLevel() == null || cam.getLinkedServerId().isEmpty()) {
			return StreamedModules.none("No Server");
		}
		return CLIENT_STATE.resolveStreamedModules(
				cam.getLinkedServerId().get(),
				cam.getDeviceId(),
				cam.getBlockPos(),
				cam.getLevel().dimension().identifier().toString()
		);
	}

	public static boolean canStreamToMonitor(ItemStack videoCamStack, BlockPos monPos, String monDimId) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || videoCamStack.isEmpty() || monPos == null || monDimId == null) {
			return false;
		}
		if (VideoCameraItem.getInternetTier(videoCamStack).isEmpty()) {
			return false;
		}
		var monOpt = CLIENT_STATE.findMonitor(monPos, monDimId);
		if (monOpt.isEmpty()) {
			return false;
		}
		var mon = monOpt.get();
		return CLIENT_STATE.canMonitorReachTarget(
				mon.pos(),
				mon.dimId,
				Optional.ofNullable(mon.localTier()),
				Optional.ofNullable(mon.linkedServerUuid()),
				mon.deviceUuid(),
				mc.player.blockPosition(),
				mc.level.dimension().identifier().toString()
		).connected();
	}
}
