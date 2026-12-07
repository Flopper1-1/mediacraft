package com.flopper.mediacraft.media;

import com.flopper.mediacraft.core.AudioQualityTier;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * MediaCraft Audio (.mca) container storing framed Opus packets and tier metadata.
 * Writes atomically via a .tmp sibling file and enforces the 20-minute maximum duration limit.
 */
public final class McaAudioContainer {
	public static final int MAGIC = 0x4D434144; // "MCAD"
	public static final byte VERSION = 1;

	public record McaFile(AudioQualityTier tier, int channels, int bitrateBps, long durationMs, List<byte[]> packets) {
	}

	private McaAudioContainer() {
	}

	public static void write(Path path, AudioQualityTier tier, List<byte[]> packets, long durationMs) throws IOException {
		Files.createDirectories(path.getParent());
		Path tmp = path.resolveSibling(path.getFileName().toString() + ".tmp");
		long clampedDuration = Math.min(Math.max(0L, durationMs), OpusAudioCodec.MAX_DURATION_MS);
		int maxPackets = (int) (OpusAudioCodec.MAX_DURATION_MS / OpusAudioCodec.FRAME_MS);
		int count = Math.min(packets.size(), maxPackets);

		try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
			out.writeInt(MAGIC);
			out.writeByte(VERSION);
			out.writeByte(tier.ordinal());
			out.writeByte(tier.getChannels());
			out.writeInt(tier.getBitrateBps());
			out.writeLong(clampedDuration);
			out.writeInt(count);
			for (int i = 0; i < count; i++) {
				byte[] pkt = packets.get(i);
				out.writeShort(pkt.length);
				out.write(pkt);
			}
		}
		Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
	}

	public static McaFile read(Path path) throws IOException {
		try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
			int magic = in.readInt();
			if (magic != MAGIC) {
				throw new IOException("Invalid .mca header magic: 0x" + Integer.toHexString(magic));
			}
			byte version = in.readByte();
			if (version != VERSION) {
				throw new IOException("Unsupported .mca version: " + version);
			}
			int tierOrd = in.readByte() & 0xFF;
			AudioQualityTier[] tiers = AudioQualityTier.values();
			AudioQualityTier tier = tierOrd < tiers.length ? tiers[tierOrd] : AudioQualityTier.COPPER;
			int channels = in.readByte() & 0xFF;
			int bitrateBps = in.readInt();
			long durationMs = in.readLong();
			int count = in.readInt();
			List<byte[]> packets = new ArrayList<>(count);
			for (int i = 0; i < count; i++) {
				int len = in.readUnsignedShort();
				byte[] pkt = in.readNBytes(len);
				if (pkt.length != len) {
					throw new IOException("Unexpected EOF reading Opus packet " + i);
				}
				packets.add(pkt);
			}
			return new McaFile(tier, channels, bitrateBps, durationMs, packets);
		}
	}
}
