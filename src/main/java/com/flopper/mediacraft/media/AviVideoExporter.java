package com.flopper.mediacraft.media;

import io.github.jaredmdobson.concentus.OpusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java RIFF AVI exporter (.mcav -> standard playable MJPEG + PCM .avi file on disk).
 */
public final class AviVideoExporter {
	private AviVideoExporter() {
	}

	private record ChunkIndexEntry(int fourCc, int flags, int offsetInMovi, int size) {
	}

	public static String sanitizeFileName(String raw) {
		if (raw == null || raw.isBlank()) {
			return "mediacraft_video";
		}
		String cleaned = raw.trim().replaceAll("[^a-zA-Z0-9._-]+", "_");
		cleaned = cleaned.replaceAll("^_+|_+$", "");
		if (cleaned.isEmpty()) {
			return "mediacraft_video";
		}
		return cleaned.length() > 64 ? cleaned.substring(0, 64) : cleaned;
	}

	public static Path exportToAvi(Path mcavPath, Path outputAviPath) throws IOException {
		try (McavContainer.McavReader reader = McavContainer.McavReader.open(mcavPath)) {
			var header = reader.getHeader();
			int frameCount = reader.getFrameIndex().size();
			if (frameCount <= 0) {
				throw new IOException("Cannot export empty video (0 frames)");
			}

			int width = header.videoTier().getWidth();
			int height = header.videoTier().getHeight();
			var firstDecoded = reader.readFrame(0, -1, -1);
			if (firstDecoded != null) {
				width = firstDecoded.width();
				height = firstDecoded.height();
			}

			long durMs = Math.max(1L, header.durationMs());
			int fps = Math.max(1, Math.min(200,
					durMs > 100 && frameCount > 1
							? (int) Math.round(frameCount * 1000.0 / durMs)
							: header.targetFps()));

			boolean hasAudio = header.hasAudio() && header.audioTier() != null && !reader.getAudioChunks().isEmpty();
			int audioChannels = hasAudio ? header.audioTier().getChannels() : 0;
			int sampleRate = OpusAudioCodec.SAMPLE_RATE;
			byte[] pcmLeBytes = new byte[0];
			if (hasAudio) {
				try {
					List<byte[]> packets = reader.getAudioChunks().stream()
							.map(McavContainer.AudioChunk::opusBytes).toList();
					short[] pcm = OpusAudioCodec.decodePackets(packets, audioChannels);
					pcmLeBytes = new byte[pcm.length * 2];
					for (int i = 0; i < pcm.length; i++) {
						pcmLeBytes[i * 2] = (byte) (pcm[i] & 0xFF);
						pcmLeBytes[i * 2 + 1] = (byte) ((pcm[i] >>> 8) & 0xFF);
					}
				} catch (OpusException e) {
					throw new IOException("Failed decoding Opus track during AVI export", e);
				}
			}

			// Build movi payload + idx1 table (offsets relative to 'movi' tag inside LIST movi)
			ByteArrayOutputStream moviBody = new ByteArrayOutputStream();
			List<ChunkIndexEntry> idx1 = new ArrayList<>(frameCount + (hasAudio ? frameCount : 0));
			int bytesPerSecAudio = sampleRate * audioChannels * 2;
			int blockAlign = Math.max(1, audioChannels * 2);
			int audioCursor = 0;

			for (int i = 0; i < frameCount; i++) {
				byte[] jpeg = reader.readRawJpegFrame(i);
				if (jpeg == null) continue;
				int vOffset = 4 + moviBody.size();
				writeChunk(moviBody, "00dc", jpeg);
				idx1.add(new ChunkIndexEntry(fourCc("00dc"), 0x00000010, vOffset, jpeg.length));

				if (hasAudio && audioCursor < pcmLeBytes.length) {
					int targetPos = (i == frameCount - 1)
							? pcmLeBytes.length
							: Math.min(pcmLeBytes.length,
							(((int) (((long) (i + 1) * bytesPerSecAudio) / fps)) / blockAlign) * blockAlign);
					int chunkLen = targetPos - audioCursor;
					if (chunkLen > 0) {
						byte[] audChunk = new byte[chunkLen];
						System.arraycopy(pcmLeBytes, audioCursor, audChunk, 0, chunkLen);
						int aOffset = 4 + moviBody.size();
						writeChunk(moviBody, "01wb", audChunk);
						idx1.add(new ChunkIndexEntry(fourCc("01wb"), 0x00000010, aOffset, chunkLen));
						audioCursor = targetPos;
					}
				}
			}

			byte[] hdrlList = buildHdrlList(width, height, fps, frameCount, hasAudio, audioChannels, sampleRate, pcmLeBytes.length);
			byte[] idx1Bytes = buildIdx1Chunk(idx1);
			byte[] moviBytes = moviBody.toByteArray();

			// Assemble RIFF AVI
			int moviListSize = 4 + moviBytes.length;
			int riffPayloadSize = 4 // "AVI "
					+ hdrlList.length
					+ 8 + moviListSize
					+ idx1Bytes.length;

			ByteBuffer out = ByteBuffer.allocate(8 + riffPayloadSize).order(ByteOrder.LITTLE_ENDIAN);
			putTag(out, "RIFF");
			out.putInt(riffPayloadSize);
			putTag(out, "AVI ");
			out.put(hdrlList);
			putTag(out, "LIST");
			out.putInt(moviListSize);
			putTag(out, "movi");
			out.put(moviBytes);
			out.put(idx1Bytes);

			if (outputAviPath.getParent() != null) {
				Files.createDirectories(outputAviPath.getParent());
			}
			Files.write(outputAviPath, out.array());
			return outputAviPath;
		}
	}

	private static byte[] buildHdrlList(
			int width, int height, int fps, int frameCount,
			boolean hasAudio, int audioChannels, int sampleRate, int totalAudioBytes
	) throws IOException {
		int microSecPerFrame = Math.max(1, 1_000_000 / Math.max(1, fps));
		int maxFrameBytes = Math.max(65536, width * height * 3);

		// avih (56 bytes)
		ByteBuffer avih = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN);
		avih.putInt(microSecPerFrame);
		avih.putInt(width * height * fps / 4); // approx max bytes/sec
		avih.putInt(0); // padding granularity
		avih.putInt(0x10); // AVIF_HASINDEX
		avih.putInt(frameCount);
		avih.putInt(0); // initial frames
		avih.putInt(hasAudio ? 2 : 1); // streams
		avih.putInt(maxFrameBytes);
		avih.putInt(width);
		avih.putInt(height);
		avih.putInt(0);
		avih.putInt(0);
		avih.putInt(0);
		avih.putInt(0);

		// Video strl
		byte[] vStrh = buildVideoStrh(fps, frameCount, maxFrameBytes, width, height);
		byte[] vStrf = buildVideoStrf(width, height);
		ByteArrayOutputStream vStrlContent = new ByteArrayOutputStream();
		writeChunk(vStrlContent, "strh", vStrh);
		writeChunk(vStrlContent, "strf", vStrf);
		byte[] vStrlList = wrapList("strl", vStrlContent.toByteArray());

		ByteArrayOutputStream hdrlContent = new ByteArrayOutputStream();
		writeChunk(hdrlContent, "avih", avih.array());
		hdrlContent.write(vStrlList);

		if (hasAudio && totalAudioBytes > 0) {
			byte[] aStrh = buildAudioStrh(audioChannels, sampleRate, totalAudioBytes);
			byte[] aStrf = buildAudioStrf(audioChannels, sampleRate);
			ByteArrayOutputStream aStrlContent = new ByteArrayOutputStream();
			writeChunk(aStrlContent, "strh", aStrh);
			writeChunk(aStrlContent, "strf", aStrf);
			hdrlContent.write(wrapList("strl", aStrlContent.toByteArray()));
		}
		return wrapList("hdrl", hdrlContent.toByteArray());
	}

	private static byte[] buildVideoStrh(int fps, int frameCount, int maxFrameBytes, int w, int h) {
		ByteBuffer b = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN);
		putTag(b, "vids");
		putTag(b, "MJPG");
		b.putInt(0); // flags
		b.putShort((short) 0); // priority
		b.putShort((short) 0); // language
		b.putInt(0); // initial frames
		b.putInt(1); // scale
		b.putInt(fps); // rate
		b.putInt(0); // start
		b.putInt(frameCount); // length
		b.putInt(maxFrameBytes);
		b.putInt(-1); // quality
		b.putInt(0); // sample size
		b.putShort((short) 0);
		b.putShort((short) 0);
		b.putShort((short) w);
		b.putShort((short) h);
		return b.array();
	}

	private static byte[] buildVideoStrf(int w, int h) {
		ByteBuffer b = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN);
		b.putInt(40); // biSize
		b.putInt(w);
		b.putInt(h);
		b.putShort((short) 1); // planes
		b.putShort((short) 24); // bitCount
		putTag(b, "MJPG");
		b.putInt(w * h * 3); // biSizeImage
		b.putInt(0);
		b.putInt(0);
		b.putInt(0);
		b.putInt(0);
		return b.array();
	}

	private static byte[] buildAudioStrh(int channels, int sampleRate, int totalAudioBytes) {
		int blockAlign = channels * 2;
		int samples = totalAudioBytes / Math.max(1, blockAlign);
		ByteBuffer b = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN);
		putTag(b, "auds");
		b.putInt(0); // PCM handler
		b.putInt(0);
		b.putShort((short) 0);
		b.putShort((short) 0);
		b.putInt(0);
		b.putInt(1); // scale
		b.putInt(sampleRate); // rate
		b.putInt(0); // start
		b.putInt(samples); // length
		b.putInt(sampleRate * blockAlign / 4);
		b.putInt(-1);
		b.putInt(blockAlign);
		b.putShort((short) 0);
		b.putShort((short) 0);
		b.putShort((short) 0);
		b.putShort((short) 0);
		return b.array();
	}

	private static byte[] buildAudioStrf(int channels, int sampleRate) {
		int blockAlign = channels * 2;
		ByteBuffer b = ByteBuffer.allocate(18).order(ByteOrder.LITTLE_ENDIAN);
		b.putShort((short) 1); // WAVE_FORMAT_PCM
		b.putShort((short) channels);
		b.putInt(sampleRate);
		b.putInt(sampleRate * blockAlign);
		b.putShort((short) blockAlign);
		b.putShort((short) 16); // bits per sample
		b.putShort((short) 0); // cbSize
		return b.array();
	}

	private static byte[] buildIdx1Chunk(List<ChunkIndexEntry> entries) throws IOException {
		ByteBuffer b = ByteBuffer.allocate(entries.size() * 16).order(ByteOrder.LITTLE_ENDIAN);
		for (ChunkIndexEntry e : entries) {
			b.putInt(e.fourCc());
			b.putInt(e.flags());
			b.putInt(e.offsetInMovi());
			b.putInt(e.size());
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		writeChunk(out, "idx1", b.array());
		return out.toByteArray();
	}

	private static byte[] wrapList(String listType, byte[] payload) {
		ByteBuffer b = ByteBuffer.allocate(12 + payload.length).order(ByteOrder.LITTLE_ENDIAN);
		putTag(b, "LIST");
		b.putInt(4 + payload.length);
		putTag(b, listType);
		b.put(payload);
		return b.array();
	}

	private static void writeChunk(ByteArrayOutputStream out, String tag, byte[] data) throws IOException {
		ByteBuffer hdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
		putTag(hdr, tag);
		hdr.putInt(data.length);
		out.write(hdr.array());
		out.write(data);
		if ((data.length & 1) != 0) {
			out.write(0);
		}
	}

	private static void putTag(ByteBuffer buf, String tag) {
		for (int i = 0; i < 4; i++) {
			buf.put((byte) tag.charAt(i));
		}
	}

	private static int fourCc(String tag) {
		return (tag.charAt(0) & 0xFF)
				| ((tag.charAt(1) & 0xFF) << 8)
				| ((tag.charAt(2) & 0xFF) << 16)
				| ((tag.charAt(3) & 0xFF) << 24);
	}
}
