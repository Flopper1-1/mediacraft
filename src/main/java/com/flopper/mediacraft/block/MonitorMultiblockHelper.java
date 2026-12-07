package com.flopper.mediacraft.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Pure multi-block rectangle solver for attachable Monitor blocks sharing the same facing.
 * Screen coordinate basis when looking at the monitor front face:
 * - +U = viewer's right = facing.getCounterClockWise()
 * - +V = up (+Y)
 * Controller is always the bottom-left block (min U, min V) of a contiguous filled rectangle (max 8x6).
 */
public final class MonitorMultiblockHelper {
	public static final int MAX_WIDTH = 8;
	public static final int MAX_HEIGHT = 6;
	private static final int MAX_SCAN_BLOCKS = 64;

	public record MonitorRect(BlockPos controllerPos, int width, int height, Direction facing) {
	}

	private MonitorMultiblockHelper() {
	}

	public static Direction screenRight(Direction facing) {
		return facing.getCounterClockWise();
	}

	/**
	 * Finds all contiguous same-facing monitor blocks in the wall plane of {@code seed}
	 * and assigns each block to a maximal filled rectangle (up to 8x6).
	 */
	public static Map<BlockPos, MonitorRect> solveWall(
			BlockPos seed,
			Direction facing,
			Predicate<BlockPos> isMatchingMonitor
	) {
		Map<BlockPos, MonitorRect> result = new HashMap<>();
		if (facing.getAxis().isVertical()) {
			return result;
		}
		Direction right = screenRight(facing);
		Direction left = right.getOpposite();

		// BFS across the 2D wall plane (left, right, up, down)
		Set<BlockPos> visited = new HashSet<>();
		Queue<BlockPos> queue = new ArrayDeque<>();
		if (isMatchingMonitor.test(seed)) {
			visited.add(seed);
			queue.add(seed);
		}
		while (!queue.isEmpty() && visited.size() < MAX_SCAN_BLOCKS) {
			BlockPos cur = queue.poll();
			for (BlockPos nb : new BlockPos[]{cur.relative(left), cur.relative(right), cur.above(), cur.below()}) {
				if (!visited.contains(nb) && isMatchingMonitor.test(nb)) {
					visited.add(nb);
					queue.add(nb);
				}
			}
		}
		if (visited.isEmpty()) {
			return result;
		}

		// Project onto (u, v) coordinates relative to seed
		record UV(int u, int v) {
		}
		Map<BlockPos, UV> posToUv = new HashMap<>();
		Map<UV, BlockPos> uvToPos = new HashMap<>();
		for (BlockPos p : visited) {
			int du = (p.getX() - seed.getX()) * right.getStepX() + (p.getZ() - seed.getZ()) * right.getStepZ();
			int dv = p.getY() - seed.getY();
			UV uv = new UV(du, dv);
			posToUv.put(p, uv);
			uvToPos.put(uv, p);
		}

		// Greedy maximal rectangle extraction ordered bottom-to-top, left-to-right
		Set<UV> unassigned = new HashSet<>(uvToPos.keySet());
		List<UV> sorted = new ArrayList<>(unassigned);
		sorted.sort((a, b) -> a.v() != b.v() ? Integer.compare(a.v(), b.v()) : Integer.compare(a.u(), b.u()));

		for (UV origin : sorted) {
			if (!unassigned.contains(origin)) continue;

			// Find maximal rectangle starting at (origin.u, origin.v)
			int bestW = 1;
			int bestH = 1;
			int maxW = 0;
			while (maxW < MAX_WIDTH && unassigned.contains(new UV(origin.u() + maxW, origin.v()))) {
				maxW++;
			}

			int curMaxW = maxW;
			for (int h = 1; h <= MAX_HEIGHT; h++) {
				int v = origin.v() + h - 1;
				int rowW = 0;
				while (rowW < curMaxW && unassigned.contains(new UV(origin.u() + rowW, v))) {
					rowW++;
				}
				if (rowW == 0) break;
				curMaxW = rowW;
				if (curMaxW * h > bestW * bestH) {
					bestW = curMaxW;
					bestH = h;
				}
			}

			BlockPos controllerPos = uvToPos.get(origin);
			MonitorRect rect = new MonitorRect(controllerPos, bestW, bestH, facing);
			for (int dv = 0; dv < bestH; dv++) {
				for (int du = 0; du < bestW; du++) {
					UV cell = new UV(origin.u() + du, origin.v() + dv);
					unassigned.remove(cell);
					result.put(uvToPos.get(cell), rect);
				}
			}
		}

		return result;
	}

	/**
	 * Recomputes multi-block monitor layout around {@code changedPos} (on place or break).
	 */
	public static void recalculateAround(Level level, BlockPos changedPos, Direction facing) {
		if (level.isClientSide() || facing.getAxis().isVertical()) {
			return;
		}
		Direction right = screenRight(facing);
		Direction left = right.getOpposite();
		Predicate<BlockPos> isSame = p -> {
			var st = level.getBlockState(p);
			return st.getBlock() instanceof MonitorBlock && st.getValue(MonitorBlock.FACING) == facing;
		};

		Set<BlockPos> seeds = new HashSet<>();
		if (isSame.test(changedPos)) {
			seeds.add(changedPos);
		}
		for (BlockPos nb : new BlockPos[]{changedPos.relative(left), changedPos.relative(right), changedPos.above(), changedPos.below()}) {
			if (isSame.test(nb)) {
				seeds.add(nb);
			}
		}

		Set<BlockPos> alreadyUpdated = new HashSet<>();
		for (BlockPos seed : seeds) {
			if (alreadyUpdated.contains(seed)) continue;
			Map<BlockPos, MonitorRect> solved = solveWall(seed, facing, isSame);

			// Group members by controllerPos so we can migrate Flash Drives / linked cameras
			// cleanly to the new controller whenever the monitor size expands or shrinks.
			Map<BlockPos, List<BlockPos>> membersByController = new HashMap<>();
			Map<BlockPos, MonitorRect> rectByController = new HashMap<>();
			for (Map.Entry<BlockPos, MonitorRect> entry : solved.entrySet()) {
				BlockPos pos = entry.getKey();
				alreadyUpdated.add(pos);
				MonitorRect rect = entry.getValue();
				membersByController.computeIfAbsent(rect.controllerPos(), k -> new ArrayList<>()).add(pos);
				rectByController.putIfAbsent(rect.controllerPos(), rect);
			}

			for (Map.Entry<BlockPos, List<BlockPos>> group : membersByController.entrySet()) {
				BlockPos newCtrl = group.getKey();
				List<BlockPos> members = group.getValue();
				MonitorRect rect = rectByController.get(newCtrl);

				if (level.getBlockEntity(newCtrl) instanceof MonitorBlockEntity targetCtrl) {
					MonitorBlockEntity carrier = null;
					if (targetCtrl.hasPersistentMediaState()) {
						carrier = targetCtrl;
					} else {
						for (BlockPos mPos : members) {
							if (level.getBlockEntity(mPos) instanceof MonitorBlockEntity cand && cand.hasPersistentMediaState()) {
								carrier = cand;
								break;
							}
						}
					}
					if (carrier != null && carrier != targetCtrl) {
						targetCtrl.transferMediaStateFrom(carrier);
						carrier.clearMediaStateWithoutSync();
					}
				}

				for (BlockPos pos : members) {
					if (level.getBlockEntity(pos) instanceof MonitorBlockEntity mbe) {
						boolean isCtrl = pos.equals(rect.controllerPos());
						if (!isCtrl && mbe.hasPersistentMediaState()) {
							mbe.clearMediaStateWithoutSync();
						}
						mbe.applyMultiblockLayout(rect.controllerPos(), rect.width(), rect.height(), isCtrl);
					}
				}
			}
		}
	}
}
