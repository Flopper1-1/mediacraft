package com.flopper.mediacraft.network;

import com.flopper.mediacraft.core.InternetQualityTier;
import net.minecraft.core.BlockPos;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;

/**
 * Pure-Java wireless mesh resolver handling base Internet Upgrade Module ranges,
 * Wireless Access Point (WAP) range/tier adoption, multi-hop WAP relays, and Diamond+ cross-dimension reach.
 */
public final class WirelessNetworkGraph {
	public record WapNode(BlockPos pos, String dimId, InternetQualityTier tier) {
	}

	public record EffectiveConnection(
			boolean connected,
			int effectiveRange,
			InternetQualityTier effectiveTier,
			int hops
	) {
		public static final EffectiveConnection DISCONNECTED = new EffectiveConnection(false, 0, null, 0);
	}

	private record HopState(BlockPos pos, int radius, int hops) {
	}

	private WirelessNetworkGraph() {
	}

	/**
	 * Resolves whether a device/monitor at {@code originPos} in {@code originDim} with {@code baseTier}
	 * can reach {@code targetPos} in {@code targetDim}, adopting range and tier from any reachable WAPs.
	 */
	public static EffectiveConnection resolveConnection(
			BlockPos originPos,
			String originDim,
			InternetQualityTier baseTier,
			BlockPos targetPos,
			String targetDim,
			Collection<WapNode> waps
	) {
		if (originPos == null || originDim == null || baseTier == null) {
			return EffectiveConnection.DISCONNECTED;
		}
		int adoptedRange = baseTier.getMaxRangeBlocks();
		InternetQualityTier bestTier = baseTier;
		Map<WapNode, Integer> visited = new HashMap<>();
		Queue<HopState> queue = new ArrayDeque<>();
		queue.add(new HopState(originPos, adoptedRange, 0));

		if (waps != null && !waps.isEmpty()) {
			while (!queue.isEmpty()) {
				HopState cur = queue.poll();
				double curRangeSq = (double) cur.radius() * cur.radius();
				double originRangeSq = (double) adoptedRange * adoptedRange;
				for (WapNode wap : waps) {
					if (wap == null || wap.tier() == null || !originDim.equals(wap.dimId())) {
						continue;
					}
					if (visited.containsKey(wap)) {
						continue;
					}
					boolean withinCur = cur.pos().distSqr(wap.pos()) <= curRangeSq;
					boolean withinOriginAdopted = originPos.distSqr(wap.pos()) <= originRangeSq;
					if (withinCur || withinOriginAdopted) {
						int nextHops = cur.hops() + 1;
						visited.put(wap, nextHops);
						int wapRange = wap.tier().getMaxRangeBlocks();
						if (wapRange > adoptedRange) {
							adoptedRange = wapRange;
						}
						bestTier = InternetQualityTier.max(bestTier, wap.tier());
						queue.add(new HopState(wap.pos(), wapRange, nextHops));
					}
				}
			}
		}

		if (targetPos == null || targetDim == null) {
			return new EffectiveConnection(false, adoptedRange, bestTier, visited.size());
		}

		if (!originDim.equals(targetDim)) {
			boolean crossDimOk = bestTier != null && bestTier.supportsCrossDimension();
			return new EffectiveConnection(crossDimOk, adoptedRange, bestTier, crossDimOk ? Math.max(1, visited.size()) : visited.size());
		}

		double adoptedSq = (double) adoptedRange * adoptedRange;
		if (originPos.distSqr(targetPos) <= adoptedSq) {
			return new EffectiveConnection(true, adoptedRange, bestTier, 0);
		}
		for (Map.Entry<WapNode, Integer> entry : visited.entrySet()) {
			WapNode wap = entry.getKey();
			int r = wap.tier().getMaxRangeBlocks();
			if (wap.pos().distSqr(targetPos) <= (double) r * r) {
				return new EffectiveConnection(true, adoptedRange, bestTier, entry.getValue());
			}
		}
		return new EffectiveConnection(false, adoptedRange, bestTier, visited.size());
	}

	/**
	 * Computes the effective range and tier at {@code originPos} after adopting all reachable WAPs.
	 */
	public static EffectiveConnection inspectCoverage(
			BlockPos originPos,
			String originDim,
			InternetQualityTier baseTier,
			Collection<WapNode> waps
	) {
		return resolveConnection(originPos, originDim, baseTier, originPos, originDim, waps);
	}
}
