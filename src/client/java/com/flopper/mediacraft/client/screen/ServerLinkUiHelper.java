package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
import com.flopper.mediacraft.network.MediaNetworkState.ConnectedDevice;
import com.flopper.mediacraft.network.MediaNetworkState.ServerEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Shared client helper for inspecting live Server connection status, source modes, and device lists.
 */
public final class ServerLinkUiHelper {
	private ServerLinkUiHelper() {
	}

	public static String describeServer(Optional<UUID> serverId, UUID deviceId) {
		return describeServer(serverId, deviceId, null, null);
	}

	public static String describeServer(
			Optional<UUID> serverId,
			UUID deviceId,
			BlockPos originPos,
			String originDimId
	) {
		if (serverId == null || serverId.isEmpty()) {
			return "Server: None (Select)";
		}
		ServerEntry srv = ClientNetworkDirectory.getServer(serverId.get());
		if (srv == null) {
			return "Server: Offline (Select)";
		}
		if (!srv.powered) {
			return "Server: OFF (" + srv.name + ")";
		}
		if (srv.networkTier() == null) {
			return "Server: No Net (" + srv.name + ")";
		}
		if (deviceId != null && srv.bannedDevices.containsKey(deviceId.toString())) {
			return "Server: BANNED (" + srv.name + ")";
		}
		if (deviceId != null && !srv.connectedDevices.containsKey(deviceId.toString())) {
			return "Server: Disc. (" + srv.name + ")";
		}
		if (originPos != null && originDimId != null) {
			var reach = ClientNetworkDirectory.resolveServerReach(originPos, originDimId, srv);
			if (!reach.connected()) {
				return "Server: Out of Range (" + srv.name + ")";
			}
		}
		return "Server: " + srv.name + " [LIVE]";
	}

	public static String describeLiveStatus(
			Optional<UUID> serverId,
			UUID deviceId,
			BlockPos originPos,
			String originDimId
	) {
		if (serverId == null || serverId.isEmpty()) {
			return "Not linked to a Server";
		}
		ServerEntry srv = ClientNetworkDirectory.getServer(serverId.get());
		if (srv == null) {
			return "Linked Server offline or broken";
		}
		if (!srv.powered) {
			return srv.name + " is turned OFF";
		}
		if (srv.networkTier() == null) {
			return srv.name + " has no Network Module";
		}
		if (deviceId != null && srv.bannedDevices.containsKey(deviceId.toString())) {
			return "BANNED from " + srv.name;
		}
		if (deviceId != null && !srv.connectedDevices.containsKey(deviceId.toString())) {
			return "Disconnected from " + srv.name;
		}
		if (originPos != null && originDimId != null) {
			var reach = ClientNetworkDirectory.resolveServerReach(originPos, originDimId, srv);
			if (!reach.connected()) {
				if (!originDimId.equals(srv.dimId) && (reach.effectiveTier() == null || !reach.effectiveTier().supportsCrossDimension())) {
					return srv.name + " needs Diamond+ Net for X-Dim";
				}
				return "Out of range of " + srv.name + " (" + reach.effectiveRange() + "m)";
			}
			String extra = originDimId.equals(srv.dimId) ? "" : " [X-Dim]";
			return "Connected to " + srv.name + extra + " (" + srv.connectedDevices.size() + "/" + srv.maxDevices() + ")";
		}
		return "Connected to " + srv.name;
	}

	public static String formatModuleSource(int mode) {
		return switch (mode) {
			case DeviceLinkData.SOURCE_PREFER_SERVER -> "Source: Prefer Server";
			case DeviceLinkData.SOURCE_LOCAL_ONLY -> "Source: Local Only";
			default -> "Source: Auto (Best)";
		};
	}

	public static int nextModuleSource(int mode) {
		return (Math.max(0, mode) + 1) % 3;
	}

	public static int countDevices(ServerEntry srv) {
		return srv != null && srv.connectedDevices != null ? srv.connectedDevices.size() : 0;
	}

	public static List<ConnectedDevice> sortedConnected(ServerEntry srv) {
		if (srv == null || srv.connectedDevices == null) return List.of();
		return new ArrayList<>(srv.connectedDevices.values());
	}

	public static String currentDimId() {
		Minecraft mc = Minecraft.getInstance();
		return (mc.level != null) ? mc.level.dimension().identifier().toString() : "minecraft:overworld";
	}
}
