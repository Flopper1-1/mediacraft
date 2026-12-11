package com.flopper.mediacraft.client.audio;

import com.flopper.mediacraft.block.ServerBlockEntity;
import com.flopper.mediacraft.block.ServerMultiblockHelper;
import com.flopper.mediacraft.registry.ModSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;

/**
 * Plays a subtle passive cooling-fan hum around ON MediaCraft Server clusters
 * and stops immediately when the server is powered OFF or out of hearing range.
 */
public final class ServerFanSoundManager {
	private static final double START_DIST_SQ = 16.0 * 16.0;
	private static final double STOP_DIST_SQ = 18.0 * 18.0;
	private static final Map<BlockPos, FanSoundInstance> ACTIVE = new HashMap<>();

	private ServerFanSoundManager() {
	}

	public static void tick() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null) {
			clear();
			return;
		}
		Vec3 playerPos = mc.player.position();
		Map<BlockPos, ServerBlockEntity> activeControllers = new HashMap<>();
		for (ServerBlockEntity sbe : ServerBlockEntity.getLoadedServers()) {
			if (sbe.getLevel() != mc.level || !sbe.isController() || !sbe.isPowered()) {
				continue;
			}
			Vec3 center = computeCenter(sbe);
			if (playerPos.distanceToSqr(center) <= START_DIST_SQ) {
				activeControllers.put(sbe.getBlockPos().immutable(), sbe);
			}
		}

		var it = ACTIVE.entrySet().iterator();
		while (it.hasNext()) {
			var entry = it.next();
			BlockPos pos = entry.getKey();
			FanSoundInstance inst = entry.getValue();
			ServerBlockEntity sbe = activeControllers.get(pos);
			if (sbe == null) {
				if (mc.level.getBlockEntity(pos) instanceof ServerBlockEntity cur
						&& cur.isController() && cur.isPowered()
						&& playerPos.distanceToSqr(computeCenter(cur)) <= STOP_DIST_SQ
						&& !inst.isStopped()) {
					inst.updateCluster(cur);
					continue;
				}
				inst.forceStop();
				it.remove();
			} else if (inst.isStopped() || !mc.getSoundManager().isActive(inst)) {
				it.remove();
			} else {
				inst.updateCluster(sbe);
			}
		}

		for (Map.Entry<BlockPos, ServerBlockEntity> e : activeControllers.entrySet()) {
			if (!ACTIVE.containsKey(e.getKey())) {
				FanSoundInstance inst = new FanSoundInstance(e.getValue(), computeCenter(e.getValue()));
				ACTIVE.put(e.getKey(), inst);
				mc.getSoundManager().play(inst);
			}
		}
	}

	private static Vec3 computeCenter(ServerBlockEntity sbe) {
		BlockPos base = sbe.getBlockPos();
		Direction facing = sbe.getFacing();
		Direction right = ServerMultiblockHelper.screenRight(facing);
		double ox = (sbe.getClusterWidth() - 1) * 0.5 * right.getStepX()
				+ (sbe.getClusterDepth() - 1) * 0.5 * facing.getStepX();
		double oy = (sbe.getClusterHeight() - 1) * 0.5;
		double oz = (sbe.getClusterWidth() - 1) * 0.5 * right.getStepZ()
				+ (sbe.getClusterDepth() - 1) * 0.5 * facing.getStepZ();
		return Vec3.atCenterOf(base).add(ox, oy, oz);
	}

	public static void clear() {
		for (FanSoundInstance inst : ACTIVE.values()) {
			inst.forceStop();
		}
		ACTIVE.clear();
	}

	private static final class FanSoundInstance extends AbstractTickableSoundInstance {
		private final BlockPos controllerPos;

		FanSoundInstance(ServerBlockEntity sbe, Vec3 center) {
			super(ModSounds.SERVER_FAN, SoundSource.BLOCKS, RandomSource.create());
			this.controllerPos = sbe.getBlockPos().immutable();
			this.looping = true;
			this.delay = 0;
			this.attenuation = Attenuation.LINEAR;
			this.pitch = 1.0f;
			updateCluster(sbe, center);
		}

		void updateCluster(ServerBlockEntity sbe) {
			updateCluster(sbe, computeCenter(sbe));
		}

		void updateCluster(ServerBlockEntity sbe, Vec3 center) {
			this.x = center.x;
			this.y = center.y;
			this.z = center.z;
			int count = Math.max(1, sbe.getClusterServerCount());
			this.volume = Math.min(0.45f, 0.24f + 0.03f * (count - 1));
		}

		@Override
		public void tick() {
			Minecraft mc = Minecraft.getInstance();
			if (mc.level == null || mc.player == null) {
				stop();
				return;
			}
			if (!(mc.level.getBlockEntity(controllerPos) instanceof ServerBlockEntity sbe)
					|| !sbe.isController() || !sbe.isPowered()) {
				stop();
			}
		}

		void forceStop() {
			this.stop();
		}
	}
}
