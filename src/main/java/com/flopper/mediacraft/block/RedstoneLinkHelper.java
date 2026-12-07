package com.flopper.mediacraft.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Queue;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Traces contiguous redstone wiring between a Monitor wall and a placed Security Camera
 * when the Monitor does not have a wireless Internet Module installed.
 */
public final class RedstoneLinkHelper {
	private static final int MAX_WIRE_NODES = 2048;

	private RedstoneLinkHelper() {
	}

	public static boolean isConnectedByRedstone(
			Level level,
			BlockPos controllerPos,
			int screenW,
			int screenH,
			Direction facing,
			BlockPos cameraPos
	) {
		if (level == null || controllerPos == null || cameraPos == null) {
			return false;
		}
		Direction right = MonitorMultiblockHelper.screenRight(facing);
		Set<BlockPos> monitorBlocks = new HashSet<>();
		for (int dv = 0; dv < Math.max(1, screenH); dv++) {
			for (int du = 0; du < Math.max(1, screenW); du++) {
				monitorBlocks.add(controllerPos.relative(right, du).above(dv));
			}
		}
		return isConnectedByWire(
				monitorBlocks,
				cameraPos,
				p -> level.isLoaded(p) && isRedstoneConductor(level.getBlockState(p)),
				MAX_WIRE_NODES
		);
	}

	/**
	 * Pure graph BFS checking whether {@code startBlocks} connects to {@code targetPos}
	 * via orthogonal or 1-block-step diagonal redstone conductor blocks.
	 */
	public static boolean isConnectedByWire(
			Set<BlockPos> startBlocks,
			BlockPos targetPos,
			Predicate<BlockPos> isWireBlock,
			int maxVisited
	) {
		if (startBlocks == null || startBlocks.isEmpty() || targetPos == null) {
			return false;
		}
		for (BlockPos s : startBlocks) {
			if (isAdjacent6(s, targetPos) || s.equals(targetPos)) {
				return true;
			}
		}

		Set<BlockPos> visited = new HashSet<>();
		Queue<BlockPos> queue = new ArrayDeque<>();

		for (BlockPos s : startBlocks) {
			for (Direction d : Direction.values()) {
				BlockPos nb = s.relative(d);
				if (nb.equals(targetPos)) {
					return true;
				}
				if (!visited.contains(nb) && isWireBlock.test(nb)) {
					visited.add(nb);
					queue.add(nb);
				}
			}
		}

		while (!queue.isEmpty() && visited.size() < maxVisited) {
			BlockPos cur = queue.poll();
			if (isAdjacent6(cur, targetPos)) {
				return true;
			}
			// Orthogonal neighbors
			for (Direction d : Direction.values()) {
				BlockPos nb = cur.relative(d);
				if (nb.equals(targetPos)) {
					return true;
				}
				if (!visited.contains(nb) && isWireBlock.test(nb)) {
					visited.add(nb);
					queue.add(nb);
				}
			}
			// Diagonal vertical step (redstone dust running up/down 1-block slopes)
			for (Direction h : Direction.Plane.HORIZONTAL) {
				for (int dy : new int[]{-1, 1}) {
					BlockPos diag = cur.relative(h).above(dy);
					if (diag.equals(targetPos)) {
						return true;
					}
					if (!visited.contains(diag) && isWireBlock.test(diag)) {
						visited.add(diag);
						queue.add(diag);
					}
				}
			}
		}
		return false;
	}

	private static boolean isAdjacent6(BlockPos a, BlockPos b) {
		int dist = Math.abs(a.getX() - b.getX()) + Math.abs(a.getY() - b.getY()) + Math.abs(a.getZ() - b.getZ());
		return dist <= 1;
	}

	public static boolean isRedstoneConductor(BlockState state) {
		Block b = state.getBlock();
		return b == Blocks.REDSTONE_WIRE
				|| b == Blocks.REPEATER
				|| b == Blocks.COMPARATOR
				|| b == Blocks.REDSTONE_TORCH
				|| b == Blocks.REDSTONE_WALL_TORCH
				|| b == Blocks.REDSTONE_BLOCK
				|| b == Blocks.TARGET
				|| b == Blocks.OBSERVER
				|| b == Blocks.LEVER
				|| b == Blocks.TRIPWIRE_HOOK
				|| b == Blocks.POWERED_RAIL
				|| b == Blocks.DETECTOR_RAIL
				|| b == Blocks.ACTIVATOR_RAIL
				|| b instanceof SecurityCameraBlock;
	}
}
