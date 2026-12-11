package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.network.MediaNetworkState.ConnectedDevice;
import com.flopper.mediacraft.network.MediaNetworkState.ServerEntry;
import com.flopper.mediacraft.network.ModNetworking.LinkDeviceServerC2SPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Shared client helper for cycling/connecting handheld or block devices to reachable MediaCraft Servers.
 */
public final class ServerLinkUiHelper {
	private ServerLinkUiHelper() {
	}

	public static String describeServer(Optional<UUID> serverId, UUID deviceId) {
		if (serverId == null || serverId.isEmpty()) {
			return "Server: None (Tap to Link)";
		}
		ServerEntry srv = ClientNetworkDirectory.getServer(serverId.get());
		if (srv == null) {
			return "Server: Offline (Disconnect)";
		}
		if (deviceId != null && srv.bannedDevices.containsKey(deviceId.toString())) {
			return "Server: BANNED on " + srv.name;
		}
		if (deviceId != null && !srv.connectedDevices.containsKey(deviceId.toString())) {
			return "Server: Disconnected (" + srv.name + ")";
		}
		return "Server: " + srv.name;
	}

	public static String cycleOrToggleHandheld(
			int handOrdinal, Optional<UUID> currentServerId, BlockPos playerPos, String dimId
	) {
		return cycleOrToggle(handOrdinal, Optional.empty(), currentServerId, playerPos, dimId);
	}

	public static String cycleOrToggleBlock(
			BlockPos blockPos, Optional<UUID> currentServerId, String dimId
	) {
		return cycleOrToggle(0, Optional.of(blockPos), currentServerId, blockPos, dimId);
	}

	private static String cycleOrToggle(
			int handOrd, Optional<BlockPos> blockPos, Optional<UUID> currentServerId,
			BlockPos originPos, String dimId
	) {
		List<ServerEntry> candidates = new ArrayList<>();
		for (ServerEntry s : ClientNetworkDirectory.getServers()) {
			if (s.networkTier() != null && ClientNetworkDirectory.isServerAvailableForBlock(originPos, dimId, s.serverId)) {
				candidates.add(s);
			}
		}
		if (currentServerId.isPresent() && (candidates.isEmpty() || isLastCandidate(candidates, currentServerId.get()))) {
			ClientPlayNetworking.send(new LinkDeviceServerC2SPayload(handOrd, blockPos, Optional.empty(), false));
			return "Disconnected from Server.";
		}
		if (candidates.isEmpty()) {
			if (currentServerId.isPresent()) {
				ClientPlayNetworking.send(new LinkDeviceServerC2SPayload(handOrd, blockPos, Optional.empty(), false));
				return "Disconnected from Server.";
			}
			return "No reachable Servers with a Network Module found!";
		}
		int nextIdx = 0;
		if (currentServerId.isPresent()) {
			for (int i = 0; i < candidates.size(); i++) {
				if (candidates.get(i).serverId.equals(currentServerId.get())) {
					nextIdx = (i + 1) % candidates.size();
					break;
				}
			}
		}
		ServerEntry chosen = candidates.get(nextIdx);
		ClientPlayNetworking.send(new LinkDeviceServerC2SPayload(handOrd, blockPos, Optional.of(chosen.serverId), true));
		return "Connecting to " + chosen.name + "...";
	}

	private static boolean isLastCandidate(List<ServerEntry> list, UUID id) {
		return !list.isEmpty() && list.get(list.size() - 1).serverId.equals(id);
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
