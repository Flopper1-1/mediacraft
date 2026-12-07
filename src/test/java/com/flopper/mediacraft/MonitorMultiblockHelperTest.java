package com.flopper.mediacraft;

import com.flopper.mediacraft.block.MonitorMultiblockHelper;
import com.flopper.mediacraft.block.MonitorMultiblockHelper.MonitorRect;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MonitorMultiblockHelperTest {
	@Test
	void mergesContiguousRectangleUpToMaxAndSelectsBottomLeftController() {
		// North-facing wall: viewer's right is WEST (-X), so X=10..12 (3 wide) and Y=64..65 (2 tall)
		// Bottom-left in viewer coords is max X (12) and min Y (64).
		Set<BlockPos> wall = new HashSet<>();
		for (int x = 10; x <= 12; x++) {
			for (int y = 64; y <= 65; y++) {
				wall.add(new BlockPos(x, y, 0));
			}
		}

		Map<BlockPos, MonitorRect> solved = MonitorMultiblockHelper.solveWall(
				new BlockPos(11, 65, 0), Direction.NORTH, wall::contains
		);

		assertEquals(6, solved.size());
		BlockPos expectedController = new BlockPos(12, 64, 0);
		for (BlockPos p : wall) {
			MonitorRect rect = solved.get(p);
			assertNotNull(rect);
			assertEquals(expectedController, rect.controllerPos());
			assertEquals(3, rect.width());
			assertEquals(2, rect.height());
		}
	}

	@Test
	void splitsLShapedWallIntoValidFilledRectangles() {
		// South-facing wall: viewer's right is EAST (+X).
		// Base 2x2 at X=0..1, Y=64..65 plus 1 extra block at X=2, Y=64
		Set<BlockPos> wall = new HashSet<>();
		wall.add(new BlockPos(0, 64, 0));
		wall.add(new BlockPos(1, 64, 0));
		wall.add(new BlockPos(0, 65, 0));
		wall.add(new BlockPos(1, 65, 0));
		wall.add(new BlockPos(2, 64, 0));

		Map<BlockPos, MonitorRect> solved = MonitorMultiblockHelper.solveWall(
				new BlockPos(0, 64, 0), Direction.SOUTH, wall::contains
		);

		assertEquals(5, solved.size());
		MonitorRect main = solved.get(new BlockPos(0, 64, 0));
		assertEquals(2, main.width());
		assertEquals(2, main.height());
		assertEquals(new BlockPos(0, 64, 0), main.controllerPos());

		MonitorRect side = solved.get(new BlockPos(2, 64, 0));
		assertEquals(1, side.width());
		assertEquals(1, side.height());
		assertEquals(new BlockPos(2, 64, 0), side.controllerPos());
	}
}
