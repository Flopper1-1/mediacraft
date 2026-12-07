package com.flopper.mediacraft;

import com.flopper.mediacraft.block.RedstoneLinkHelper;
import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.PhotoResolution;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.media.AudioFileImporter;
import com.flopper.mediacraft.media.AviVideoExporter;
import com.flopper.mediacraft.media.McavAsyncWriter;
import com.flopper.mediacraft.media.McavContainer;
import com.flopper.mediacraft.media.OpusAudioCodec;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class BodycamAndCameraFeaturesTest {
	@Test
	void photoResolutionsToggleBetween480pAnd720p() {
		assertEquals(PhotoResolution.P480, PhotoResolution.P720.next());
		assertEquals(PhotoResolution.P720, PhotoResolution.P480.next());
		assertEquals(1280, PhotoResolution.P720.getWidth());
		assertEquals(720, PhotoResolution.P720.getHeight());
		assertEquals(854, PhotoResolution.P480.getWidth());
		assertEquals(480, PhotoResolution.P480.getHeight());
	}

	@Test
	void darkFramesRecordBlackPixelsWhileAudioContinues(@TempDir Path tempDir) throws Exception {
		Path out = tempDir.resolve("dark_with_audio.mcav");
		Path tmp = tempDir.resolve("dark_with_audio.mcav.tmp");

		short[] stereo = new short[OpusAudioCodec.FRAME_SIZE * 2];
		for (int i = 0; i < stereo.length; i++) {
			stereo[i] = (short) (Math.sin(i * 0.05) * 9000);
		}

		try (McavAsyncWriter writer = new McavAsyncWriter(out, VideoQualityTier.COPPER, AudioQualityTier.IRON)) {
			assertTrue(Files.exists(tmp), ".tmp file should be used during live recording");
			assertFalse(Files.exists(out), "final .mcav must not exist before atomic close()");
			assertTrue(writer.submitDarkFrame(0L));
			writer.submitAudioFrame20ms(stereo, 0L);
			assertTrue(writer.submitDarkFrame(100L));
		}

		assertFalse(Files.exists(tmp), ".tmp file should be moved on close()");
		assertTrue(Files.isRegularFile(out));

		try (McavContainer.McavReader reader = McavContainer.McavReader.open(out)) {
			assertTrue(reader.getHeader().hasAudio());
			assertEquals(2, reader.getHeader().videoFrameCount());
			assertEquals(1, reader.getHeader().audioPacketCount());
			McavContainer.DecodedFrame f = reader.readFrame(0, null);
			assertNotNull(f);
			int firstPx = f.argbPixels()[0];
			int r = (firstPx >>> 16) & 0xFF;
			int g = (firstPx >>> 8) & 0xFF;
			int b = firstPx & 0xFF;
			assertTrue(r < 12 && g < 12 && b < 12, "Dark frame must be near-black, got RGB=" + r + "," + g + "," + b);
		}
	}

	@Test
	void videoEnforces20MinuteLimitAndOptimizationDownscale(@TempDir Path tempDir) throws Exception {
		assertEquals(20L * 60L * 1000L, McavAsyncWriter.MAX_VIDEO_DURATION_MS);

		Path out = tempDir.resolve("opt_capped.mcav");
		try (McavAsyncWriter writer = new McavAsyncWriter(
				out, VideoQualityTier.DIAMOND, AudioQualityTier.DIAMOND, 240, 32
		)) {
			assertEquals(240, writer.getTargetHeight());
			assertTrue(writer.submitDarkFrame(0L));
			assertTrue(writer.submitDarkFrame(50L));
			assertTrue(writer.submitDarkFrame(120L));
			assertFalse(
					writer.submitDarkFrame(McavAsyncWriter.MAX_VIDEO_DURATION_MS + 1000L),
					"Frames past 20-minute cap must be rejected"
			);
		}

		try (McavContainer.McavReader reader = McavContainer.McavReader.open(out)) {
			McavContainer.DecodedFrame f = reader.readFrame(0, -1, -1);
			assertNotNull(f);
			assertEquals(240, f.height());
			assertEquals(2, reader.getEffectiveFrameSequence(10).size());
		}

		short[] stereo = new short[OpusAudioCodec.FRAME_SIZE * 2];
		for (int i = 0; i < OpusAudioCodec.FRAME_SIZE; i++) {
			stereo[i * 2] = (short) (Math.sin(i * 0.1) * 10000);
			stereo[i * 2 + 1] = 0;
		}
		short[] downscaled = OpusAudioCodec.applyCustomAudioDownscale(stereo, 2, 16, true);
		assertEquals(stereo.length, downscaled.length);
		assertEquals(downscaled[10], downscaled[11], "Force mono must output identical L/R samples");
	}

	@Test
	void aviExportAndRemainingCapacityCapsWorkCleanly(@TempDir Path tempDir) throws Exception {
		Path mcav = tempDir.resolve("clip.mcav");
		short[] stereo = new short[OpusAudioCodec.FRAME_SIZE * 2];
		for (int i = 0; i < stereo.length; i++) {
			stereo[i] = (short) (Math.sin(i * 0.08) * 6000);
		}
		long customRemainingMs = 5000L;
		try (McavAsyncWriter writer = new McavAsyncWriter(
				mcav, VideoQualityTier.COPPER, AudioQualityTier.COPPER, 0, 0, customRemainingMs
		)) {
			assertTrue(writer.submitDarkFrame(0L));
			writer.submitAudioFrame20ms(stereo, 0L);
			assertTrue(writer.submitDarkFrame(100L));
			writer.submitAudioFrame20ms(stereo, 20L);
			assertFalse(writer.submitDarkFrame(6000L), "Frames exceeding remaining capacity must be rejected");
		}

		Path avi = tempDir.resolve("exported.avi");
		AviVideoExporter.exportToAvi(mcav, avi);
		assertTrue(Files.isRegularFile(avi));
		byte[] bytes = Files.readAllBytes(avi);
		String ascii = new String(bytes, StandardCharsets.US_ASCII);
		assertEquals("RIFF", ascii.substring(0, 4));
		assertEquals("AVI ", ascii.substring(8, 12));
		assertTrue(ascii.contains("hdrl"));
		assertTrue(ascii.contains("movi"));
		assertTrue(ascii.contains("00dc"));
		assertTrue(ascii.contains("01wb"));
		assertTrue(ascii.contains("idx1"));

		// Verify AudioFileImporter honors custom remaining duration cap
		short[] fiveSecPcm = new short[48000 * 5];
		byte[] wavBytes = buildMonoWav(48000, fiveSecPcm);
		Path wavPath = tempDir.resolve("test.wav");
		Files.write(wavPath, wavBytes);
		Path mcaOut = tempDir.resolve("clamped.mca");
		long encodedDur = AudioFileImporter.importToMca(wavPath, mcaOut, AudioQualityTier.IRON, AudioFilter.NONE, 1000L);
		assertEquals(1000L, encodedDur, "Importer must clamp audio duration to remaining disk capacity");
	}

	@Test
	void internetModuleTiersAndRedstoneWireConnectivityWorkAsSpecified() {
		assertEquals(40, InternetQualityTier.COPPER.getMaxRangeBlocks());
		assertEquals(100, InternetQualityTier.IRON.getMaxRangeBlocks());
		assertEquals(250, InternetQualityTier.GOLD.getMaxRangeBlocks());
		assertEquals(500, InternetQualityTier.DIAMOND.getMaxRangeBlocks());
		assertEquals(2000, InternetQualityTier.NETHERITE.getMaxRangeBlocks());

		Set<BlockPos> monitorWall = Set.of(new BlockPos(0, 64, 0), new BlockPos(1, 64, 0));
		Set<BlockPos> wires = Set.of(
				new BlockPos(2, 64, 0),
				new BlockPos(3, 64, 0),
				new BlockPos(4, 65, 0) // 1-block slope step up!
		);
		BlockPos camConnected = new BlockPos(5, 65, 0);
		BlockPos camDisconnected = new BlockPos(8, 65, 0);

		assertTrue(RedstoneLinkHelper.isConnectedByWire(monitorWall, camConnected, wires::contains, 512));
		assertFalse(RedstoneLinkHelper.isConnectedByWire(monitorWall, camDisconnected, wires::contains, 512));
	}

	private static byte[] buildMonoWav(int sampleRate, short[] samples) {
		int dataBytes = samples.length * 2;
		java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44 + dataBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
		b.put("RIFF".getBytes(StandardCharsets.US_ASCII));
		b.putInt(36 + dataBytes);
		b.put("WAVE".getBytes(StandardCharsets.US_ASCII));
		b.put("fmt ".getBytes(StandardCharsets.US_ASCII));
		b.putInt(16);
		b.putShort((short) 1);
		b.putShort((short) 1);
		b.putInt(sampleRate);
		b.putInt(sampleRate * 2);
		b.putShort((short) 2);
		b.putShort((short) 16);
		b.put("data".getBytes(StandardCharsets.US_ASCII));
		b.putInt(dataBytes);
		for (short s : samples) {
			b.putShort(s);
		}
		return b.array();
	}
}
