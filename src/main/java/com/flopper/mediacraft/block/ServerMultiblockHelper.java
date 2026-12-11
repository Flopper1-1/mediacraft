package com.flopper.mediacraft.block;

import com.flopper.mediacraft.network.MediaNetworkState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Pure multi-block cluster solver for adjacent same-facing Server blocks forming
 * contiguous filled square/rectangle arrays (wall WxH or flat floor WxD, up to 8x6).
 * Linked Servers share the same modules, power state, password, and gain bonus device slots per tier.
 */
public final class ServerMultiblockHelper {
	public static final int MAX_WIDTH = 8;
	public static final int MAX_HEIGHT = 6;
	private static final int MAX_SCAN_BLOCKS = 64;

	public record ServerCluster(BlockPos controllerPos, int width, int height, int depth, Direction facing) {
		public int serverCount() {
			return Math.max(1, width) * Math.max(1, height) * Math.max(1, depth);
		}

		public String sizeLabel() {
			if (depth > 1 && height == 1) {
				return width + "x" + depth;
			}
			return width + "x" + height;
		}
	}

	private ServerMultiblockHelper() {
	}

	public static Direction screenRight(Direction facing) {
		return facing.getCounterClockWise();
	}

	/**
	 * Solves all contiguous same-facing Server blocks around {@code seed} into filled
	 * rectangular/square clusters (either a vertical wall slice in U/V or a flat floor slice in U/D).
	 * Non-rectangular / L-shaped attachments split cleanly into maximal filled rectangles so
	 * an irregular shape never becomes one invalid merged cluster.
	 */
	public static Map<BlockPos, ServerCluster> solveClusters(
			BlockPos seed,
			Direction facing,
			Predicate<BlockPos> isMatchingServer
	) {
		Map<BlockPos, ServerCluster> result = new HashMap<>();
		if (facing.getAxis().isVertical()) {
			return result;
		}
		Direction right = screenRight(facing);
		Direction left = right.getOpposite();
		Direction fwd = facing;
		Direction back = facing.getOpposite();

		// Discover flat-floor (same Y) vs vertical-wall neighbors
		Set<BlockPos> flatVisited = new HashSet<>();
		Queue<BlockPos> flatQ = new ArrayDeque<>();
		boolean anyVerticalNeighbor = false;
		if (isMatchingServer.test(seed)) {
			flatVisited.add(seed);
			flatQ.add(seed);
		}
		while (!flatQ.isEmpty() && flatVisited.size() < MAX_SCAN_BLOCKS) {
			BlockPos cur = flatQ.poll();
			if (isMatchingServer.test(cur.above()) || isMatchingServer.test(cur.below())) {
				anyVerticalNeighbor = true;
			}
			for (BlockPos nb : new BlockPos[]{cur.relative(left), cur.relative(right), cur.relative(fwd), cur.relative(back)}) {
				if (!flatVisited.contains(nb) && isMatchingServer.test(nb)) {
					flatVisited.add(nb);
					flatQ.add(nb);
				}
			}
		}

		// If the entire connected component lies flat on a single Y level (e.g. a 2x2 floor array),
		// partition it into filled rectangles in (U, D).
		if (!anyVerticalNeighbor && !flatVisited.isEmpty()) {
			boolean hasDepth = false;
			int minD = Integer.MAX_VALUE;
			int maxD = Integer.MIN_VALUE;
			for (BlockPos p : flatVisited) {
				int d = (p.getX() - seed.getX()) * fwd.getStepX() + (p.getZ() - seed.getZ()) * fwd.getStepZ();
				minD = Math.min(minD, d);
				maxD = Math.max(maxD, d);
			}
			hasDepth = (maxD - minD) > 0;
			if (hasDepth) {
				solve2DPlane(seed, flatVisited, facing, right, fwd, true, result);
				return result;
			}
		}

		// Otherwise solve the vertical wall plane (U, V) at seed's depth slice.
		Set<BlockPos> wallVisited = new HashSet<>();
		Queue<BlockPos> wallQ = new ArrayDeque<>();
		if (isMatchingServer.test(seed)) {
			wallVisited.add(seed);
			wallQ.add(seed);
		}
		while (!wallQ.isEmpty() && wallVisited.size() < MAX_SCAN_BLOCKS) {
			BlockPos cur = wallQ.poll();
			for (BlockPos nb : new BlockPos[]{cur.relative(left), cur.relative(right), cur.above(), cur.below()}) {
				if (!wallVisited.contains(nb) && isMatchingServer.test(nb)) {
					wallVisited.add(nb);
					wallQ.add(nb);
				}
			}
		}
		if (!wallVisited.isEmpty()) {
			solve2DPlane(seed, wallVisited, facing, right, Direction.UP, false, result);
		}
		return result;
	}

	private static void solve2DPlane(
			BlockPos seed,
			Set<BlockPos> visited,
			Direction facing,
			Direction uAxis,
			Direction vAxis,
			boolean horizontalDepthMode,
			Map<BlockPos, ServerCluster> out
	) {
		record UV(int u, int v) {
		}
		Map<UV, BlockPos> uvToPos = new HashMap<>();
		for (BlockPos p : visited) {
			int du = (p.getX() - seed.getX()) * uAxis.getStepX() + (p.getZ() - seed.getZ()) * uAxis.getStepZ();
			int dv = (p.getY() - seed.getY()) * vAxis.getStepY()
					+ (p.getX() - seed.getX()) * vAxis.getStepX()
					+ (p.getZ() - seed.getZ()) * vAxis.getStepZ();
			uvToPos.put(new UV(du, dv), p);
		}

		Set<UV> unassigned = new HashSet<>(uvToPos.keySet());
		List<UV> sorted = new ArrayList<>(unassigned);
		sorted.sort((a, b) -> a.v() != b.v() ? Integer.compare(a.v(), b.v()) : Integer.compare(a.u(), b.u()));

		for (UV origin : sorted) {
			if (!unassigned.contains(origin)) continue;

			int bestW = 1;
			int bestV = 1;
			int maxW = 0;
			while (maxW < MAX_WIDTH && unassigned.contains(new UV(origin.u() + maxW, origin.v()))) {
				maxW++;
			}

			int curMaxW = maxW;
			for (int spanV = 1; spanV <= MAX_HEIGHT; spanV++) {
				int v = origin.v() + spanV - 1;
				int rowW = 0;
				while (rowW < curMaxW && unassigned.contains(new UV(origin.u() + rowW, v))) {
					rowW++;
				}
				if (rowW == 0) break;
				curMaxW = rowW;
				if (curMaxW * spanV > bestW * bestV) {
					bestW = curMaxW;
					bestV = spanV;
				}
			}

			BlockPos controllerPos = uvToPos.get(origin);
			int h = horizontalDepthMode ? 1 : bestV;
			int d = horizontalDepthMode ? bestV : 1;
			ServerCluster cluster = new ServerCluster(controllerPos, bestW, h, d, facing);
			for (int dv = 0; dv < bestV; dv++) {
				for (int du = 0; du < bestW; du++) {
					UV cell = new UV(origin.u() + du, origin.v() + dv);
					unassigned.remove(cell);
					out.put(uvToPos.get(cell), cluster);
				}
			}
		}
	}

	/**
	 * Recomputes multi-block Server clusters around {@code changedPos} on place/break.
	 */
	public static void recalculateAround(Level level, BlockPos changedPos, Direction facing) {
		if (level.isClientSide() || facing.getAxis().isVertical()) {
			return;
		}
		Direction right = screenRight(facing);
		Direction left = right.getOpposite();
		Predicate<BlockPos> isSame = p -> {
			var st = level.getBlockState(p);
			return st.getBlock() instanceof ServerBlock && st.getValue(ServerBlock.FACING) == facing;
		};

		Set<BlockPos> seeds = new HashSet<>();
		if (isSame.test(changedPos)) {
			seeds.add(changedPos);
		}
		for (BlockPos nb : new BlockPos[]{
				changedPos.relative(left), changedPos.relative(right),
				changedPos.above(), changedPos.below(),
				changedPos.relative(facing), changedPos.relative(facing.getOpposite())
		}) {
			if (isSame.test(nb)) {
				seeds.add(nb);
			}
		}

		Set<BlockPos> alreadyUpdated = new HashSet<>();
		for (BlockPos seed : seeds) {
			if (alreadyUpdated.contains(seed)) continue;
			Map<BlockPos, ServerCluster> solved = solveClusters(seed, facing, isSame);

			Map<BlockPos, List<BlockPos>> membersByCtrl = new HashMap<>();
			Map<BlockPos, ServerCluster> clusterByCtrl = new HashMap<>();
			for (Map.Entry<BlockPos, ServerCluster> entry : solved.entrySet()) {
				BlockPos pos = entry.getKey();
				alreadyUpdated.add(pos);
				ServerCluster cluster = entry.getValue();
				membersByCtrl.computeIfAbsent(cluster.controllerPos(), k -> new ArrayList<>()).add(pos);
				clusterByCtrl.putIfAbsent(cluster.controllerPos(), cluster);
			}

			for (Map.Entry<BlockPos, List<BlockPos>> group : membersByCtrl.entrySet()) {
				BlockPos newCtrlPos = group.getKey();
				List<BlockPos> members = group.getValue();
				ServerCluster cluster = clusterByCtrl.get(newCtrlPos);

				if (level.getBlockEntity(newCtrlPos) instanceof ServerBlockEntity targetCtrl) {
					ServerBlockEntity carrier = null;
					if (targetCtrl.hasPersistentState()) {
						carrier = targetCtrl;
					} else {
						for (BlockPos mPos : members) {
							if (level.getBlockEntity(mPos) instanceof ServerBlockEntity cand && cand.hasPersistentState()) {
								carrier = cand;
								break;
							}
						}
					}
					if (carrier != null && carrier != targetCtrl) {
						UUID obsoleteId = targetCtrl.getServerId();
						targetCtrl.transferStateFrom(carrier);
						carrier.clearStateWithoutSync();
						if (obsoleteId != null && !obsoleteId.equals(targetCtrl.getServerId())) {
							MediaNetworkState.getServerState().removeServer(obsoleteId);
						}
					}

					// If a second populated server was merged into this cluster, safely drop its extra modules
					// and remove its obsolete registry ID so no items are lost or duplicated.
					for (BlockPos mPos : members) {
						if (!mPos.equals(newCtrlPos) && level.getBlockEntity(mPos) instanceof ServerBlockEntity extra
								&& extra.hasPersistentState()) {
							dropExtraModules(level, newCtrlPos, extra);
							UUID obsoleteExtra = extra.getServerId();
							extra.clearStateWithoutSync();
							if (obsoleteExtra != null && !obsoleteExtra.equals(targetCtrl.getServerId())) {
								MediaNetworkState.getServerState().removeServer(obsoleteExtra);
							}
						}
					}
				}

				for (BlockPos pos : members) {
					if (level.getBlockEntity(pos) instanceof ServerBlockEntity sbe) {
						boolean isCtrl = pos.equals(cluster.controllerPos());
						sbe.applyClusterLayout(
								cluster.controllerPos(),
								cluster.width(),
								cluster.height(),
								cluster.depth(),
								isCtrl
						);
						if (level.getBlockEntity(cluster.controllerPos()) instanceof ServerBlockEntity ctrl) {
							sbe.syncPoweredBlockState(ctrl.isPowered());
						}
					}
				}
			}
		}
	}

	private static void dropExtraModules(Level level, BlockPos dropPos, ServerBlockEntity extra) {
		dropStack(level, dropPos, extra.getNetworkModule());
		dropStack(level, dropPos, extra.getVideoModule());
		dropStack(level, dropPos, extra.getAudioModule());
	}

	private static void dropStack(Level level, BlockPos pos, ItemStack stack) {
		if (!stack.isEmpty()) {
			level.addFreshEntity(new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack.copy()));
		}
	}
}
