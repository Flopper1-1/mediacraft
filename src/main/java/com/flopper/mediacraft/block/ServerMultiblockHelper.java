package com.flopper.mediacraft.block;

import com.flopper.mediacraft.network.MediaNetworkState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Pure multi-block cluster & Wire network solver for MediaCraft Servers:
 * 1) Adjacent Servers only merge if they share the same FACING and form a complete filled
 *    square/rectangle (up to 8x6).
 * 2) Wire blocks (gravity-free, surface-independent) can connect any valid Servers/clusters
 *    across distances so they share modules, Hard Drive storage, power, password, and bonus capacity.
 */
public final class ServerMultiblockHelper {
	public static final int MAX_WIDTH = 8;
	public static final int MAX_HEIGHT = 6;
	private static final int MAX_SCAN_BLOCKS = 64;
	private static final int MAX_WIRE_SCAN = 256;

	public record ServerCluster(BlockPos controllerPos, int width, int height, int depth, Direction facing, int totalServerCount, boolean wired) {
		public ServerCluster(BlockPos controllerPos, int width, int height, int depth, Direction facing) {
			this(controllerPos, width, height, depth, facing, Math.max(1, width) * Math.max(1, height) * Math.max(1, depth), false);
		}

		public int serverCount() {
			return Math.max(1, totalServerCount);
		}

		public String sizeLabel() {
			if (wired) {
				return serverCount() + "u Wire";
			}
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
	 * Solves contiguous same-facing Server blocks around {@code seed} into filled
	 * rectangular/square clusters (without crossing wires).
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

		if (!anyVerticalNeighbor && !flatVisited.isEmpty()) {
			int minD = Integer.MAX_VALUE;
			int maxD = Integer.MIN_VALUE;
			for (BlockPos p : flatVisited) {
				int d = (p.getX() - seed.getX()) * fwd.getStepX() + (p.getZ() - seed.getZ()) * fwd.getStepZ();
				minD = Math.min(minD, d);
				maxD = Math.max(maxD, d);
			}
			if ((maxD - minD) > 0) {
				solve2DPlane(seed, flatVisited, facing, right, fwd, true, result);
				return result;
			}
		}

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
	 * Pure-Java Wire + Cluster network solver.
	 * Discovers all Server positions reachable from {@code startPos} through any combination of adjacent
	 * Server blocks and Wire blocks, partitions each same-facing adjacent region into strict rectangles,
	 * and merges ONLY rectangular clusters linked through Wire paths.
	 */
	public static Map<BlockPos, ServerCluster> solveWireNetwork(
			BlockPos startPos,
			Predicate<BlockPos> isServer,
			Predicate<BlockPos> isWire,
			Function<BlockPos, Direction> facingOf
	) {
		Set<BlockPos> allServers = new HashSet<>();
		Set<BlockPos> allWires = new HashSet<>();
		Queue<BlockPos> q = new ArrayDeque<>();
		Set<BlockPos> seen = new HashSet<>();

		if (isServer.test(startPos) || isWire.test(startPos)) {
			q.add(startPos);
			seen.add(startPos);
		}
		while (!q.isEmpty() && seen.size() < MAX_WIRE_SCAN) {
			BlockPos cur = q.poll();
			if (isServer.test(cur)) allServers.add(cur);
			else if (isWire.test(cur)) allWires.add(cur);
			for (Direction d : Direction.values()) {
				BlockPos nb = cur.relative(d);
				if (!seen.contains(nb) && (isServer.test(nb) || isWire.test(nb))) {
					seen.add(nb);
					q.add(nb);
				}
			}
		}

		// Step 1: Solve local adjacent square/rectangle clusters per server
		Map<BlockPos, ServerCluster> localMap = new HashMap<>();
		for (BlockPos sp : allServers) {
			if (localMap.containsKey(sp)) continue;
			Direction f = facingOf.apply(sp);
			Map<BlockPos, ServerCluster> local = solveClusters(sp, f,
					pos -> isServer.test(pos) && facingOf.apply(pos) == f);
			localMap.putAll(local);
		}

		// Step 2: Group members by their local cluster controller
		Map<BlockPos, List<BlockPos>> membersByLocalCtrl = new LinkedHashMap<>();
		for (var e : localMap.entrySet()) {
			membersByLocalCtrl.computeIfAbsent(e.getValue().controllerPos(), k -> new ArrayList<>()).add(e.getKey());
		}

		// Step 3: Merge local clusters only if connected via Wire paths (never directly across facing/L-shape boundary)
		Map<BlockPos, ServerCluster> finalResult = new HashMap<>();
		Set<BlockPos> processedLocalCtrls = new HashSet<>();

		for (BlockPos ctrlSeed : membersByLocalCtrl.keySet()) {
			if (processedLocalCtrls.contains(ctrlSeed)) continue;

			Set<BlockPos> networkLocalCtrls = new HashSet<>();
			Set<BlockPos> visitedWires = new HashSet<>();
			Queue<BlockPos> clusterQ = new ArrayDeque<>();
			networkLocalCtrls.add(ctrlSeed);
			clusterQ.add(ctrlSeed);

			while (!clusterQ.isEmpty()) {
				BlockPos curCtrl = clusterQ.poll();
				List<BlockPos> members = membersByLocalCtrl.getOrDefault(curCtrl, List.of());
				// Find all wires touching any member of curCtrl, then flood-fill wires to find other local clusters
				Queue<BlockPos> wireQ = new ArrayDeque<>();
				for (BlockPos m : members) {
					for (Direction d : Direction.values()) {
						BlockPos nb = m.relative(d);
						if (allWires.contains(nb) && visitedWires.add(nb)) {
							wireQ.add(nb);
						}
					}
				}
				while (!wireQ.isEmpty()) {
					BlockPos w = wireQ.poll();
					for (Direction d : Direction.values()) {
						BlockPos nb = w.relative(d);
						if (allWires.contains(nb) && visitedWires.add(nb)) {
							wireQ.add(nb);
						} else if (localMap.containsKey(nb)) {
							BlockPos touchedCtrl = localMap.get(nb).controllerPos();
							if (networkLocalCtrls.add(touchedCtrl)) {
								clusterQ.add(touchedCtrl);
							}
						}
					}
				}
			}

			processedLocalCtrls.addAll(networkLocalCtrls);
			List<BlockPos> networkMembers = new ArrayList<>();
			for (BlockPos lc : networkLocalCtrls) {
				networkMembers.addAll(membersByLocalCtrl.getOrDefault(lc, List.of()));
			}
			boolean isWired = networkLocalCtrls.size() > 1;
			if (!isWired) {
				ServerCluster single = localMap.get(ctrlSeed);
				for (BlockPos m : networkMembers) {
					finalResult.put(m, single);
				}
			} else {
				BlockPos netController = networkMembers.stream()
						.min(Comparator.<BlockPos>comparingInt(BlockPos::getY).thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getZ))
						.orElse(ctrlSeed);
				Direction netFacing = facingOf.apply(netController);
				ServerCluster merged = new ServerCluster(
						netController, 1, 1, 1, netFacing, networkMembers.size(), true
				);
				for (BlockPos m : networkMembers) {
					finalResult.put(m, merged);
				}
			}
		}
		return finalResult;
	}

	/**
	 * Backwards-compatible wrapper recomputing around {@code changedPos}.
	 */
	public static void recalculateAround(Level level, BlockPos changedPos, Direction facing) {
		recalculateNetworkAround(level, changedPos);
	}

	/**
	 * Recomputes all Server clusters & Wire-linked server networks touching {@code changedPos}.
	 */
	public static void recalculateNetworkAround(Level level, BlockPos changedPos) {
		if (level.isClientSide()) {
			return;
		}
		Predicate<BlockPos> isServer = p -> level.getBlockState(p).getBlock() instanceof ServerBlock;
		Predicate<BlockPos> isWire = p -> level.getBlockState(p).getBlock() instanceof WireBlock;
		Function<BlockPos, Direction> facingOf = p -> {
			var st = level.getBlockState(p);
			return st.hasProperty(ServerBlock.FACING) ? st.getValue(ServerBlock.FACING) : Direction.NORTH;
		};

		Set<BlockPos> seeds = new HashSet<>();
		if (isServer.test(changedPos) || isWire.test(changedPos)) {
			seeds.add(changedPos);
		}
		for (Direction d : Direction.values()) {
			BlockPos nb = changedPos.relative(d);
			if (isServer.test(nb) || isWire.test(nb)) {
				seeds.add(nb);
			}
		}

		Set<BlockPos> alreadyProcessed = new HashSet<>();
		for (BlockPos seed : seeds) {
			if (alreadyProcessed.contains(seed)) continue;
			Map<BlockPos, ServerCluster> solved = solveWireNetwork(seed, isServer, isWire, facingOf);

			Map<BlockPos, List<BlockPos>> membersByCtrl = new LinkedHashMap<>();
			Map<BlockPos, ServerCluster> clusterByCtrl = new HashMap<>();
			for (Map.Entry<BlockPos, ServerCluster> e : solved.entrySet()) {
				alreadyProcessed.add(e.getKey());
				BlockPos ctrl = e.getValue().controllerPos();
				membersByCtrl.computeIfAbsent(ctrl, k -> new ArrayList<>()).add(e.getKey());
				clusterByCtrl.putIfAbsent(ctrl, e.getValue());
			}

			// Detect split when one controller previously owned servers that now sit in multiple separate networks
			Set<UUID> claimedServerIds = new HashSet<>();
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
					if (!claimedServerIds.add(targetCtrl.getServerId())) {
						// Split component had same UUID as another surviving network; mint fresh UUID for empty split half
						targetCtrl.assignFreshServerId();
						claimedServerIds.add(targetCtrl.getServerId());
					}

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
						sbe.applyNetworkLayout(
								cluster.controllerPos(),
								cluster.width(),
								cluster.height(),
								cluster.depth(),
								cluster.serverCount(),
								cluster.wired(),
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
		dropStack(level, dropPos, extra.getHardDriveModule());
	}

	private static void dropStack(Level level, BlockPos pos, ItemStack stack) {
		if (!stack.isEmpty()) {
			level.addFreshEntity(new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack.copy()));
		}
	}
}
