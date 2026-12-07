package com.flopper.mediacraft;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.media.McaAudioContainer;
import com.flopper.mediacraft.media.McavAsyncWriter;
import com.flopper.mediacraft.media.McavContainer;
import com.flopper.mediacraft.media.OpusAudioCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class McavContainerTest {
	@Test
	void mcaWriteAndReadRoundTrip(@TempDir Path tempDir) throws Exception {
		Path mca = tempDir.resolve("test.mca");
		short[] pcm = new short[OpusAudioCodec.FRAME_SIZE * 5];
		for (int i = 0; i < pcm.length; i++) {
			pcm[i] = (short) (Math.sin(i * 0.05) * 10000);
		}
		List<byte[]> packets = OpusAudioCodec.encodePcm(pcm, 1, AudioQualityTier.IRON, OpusAudioCodec.MAX_DURATION_MS);
		McaAudioContainer.write(mca, AudioQualityTier.IRON, packets, 100L);

		McaAudioContainer.McaFile read = McaAudioContainer.read(mca);
		assertEquals(AudioQualityTier.IRON, read.tier());
		assertEquals(32_000, read.bitrateBps());
		assertEquals(1, read.channels());
		assertEquals(100L, read.durationMs());
		assertEquals(packets.size(), read.packets().size());
	}

	@Test
	void silentVideoWithoutAudioModule(@TempDir Path tempDir) throws Exception {
		Path mcav = tempDir.resolve("silent.mcav");
		int[] frame = new int[256 * 144];
		try (McavAsyncWriter writer = new McavAsyncWriter(mcav, VideoQualityTier.COPPER, null)) {
			assertTrue(writer.submitFrame(frame, 256, 144, 0L));
			// Attempt to submit audio — must be ignored when no Audio Module was installed
			writer.submitAudioFrame20ms(new short[OpusAudioCodec.FRAME_SIZE * 2], 0L);
			assertTrue(writer.submitFrame(frame, 256, 144, 100L));
		}

		try (McavContainer.McavReader reader = McavContainer.McavReader.open(mcav)) {
			assertFalse(reader.getHeader().hasAudio());
			assertNull(reader.getHeader().audioTier());
			assertEquals(2, reader.getHeader().videoFrameCount());
			assertEquals(0, reader.getHeader().audioPacketCount());
			assertTrue(reader.getAudioChunks().isEmpty());
		}
	}

	@Test
	void avVideoSeekAndPreviewDownscale(@TempDir Path tempDir) throws Exception {
		Path mcav = tempDir.resolve("av.mcav");
		int w = 1280;
		int h = 720;
		int[] frame = new int[w * h];
		for (int i = 0; i < frame.length; i++) {
			frame[i] = 0xFF336699;
		}
		short[] stereo = new short[OpusAudioCodec.FRAME_SIZE * 2];
		for (int i = 0; i < stereo.length; i++) {
			stereo[i] = (short) (Math.sin(i * 0.04) * 8000);
		}

		try (McavAsyncWriter writer = new McavAsyncWriter(mcav, VideoQualityTier.GOLD, AudioQualityTier.DIAMOND)) {
			writer.submitFrame(frame, w, h, 0L);
			writer.submitAudioFrame20ms(stereo, 0L);
			writer.submitFrame(frame, w, h, 50L);
			writer.submitFrame(frame, w, h, 100L);
		}

		try (McavContainer.McavReader reader = McavContainer.McavReader.open(mcav)) {
			assertTrue(reader.getHeader().hasAudio());
			assertEquals(VideoQualityTier.GOLD, reader.getHeader().videoTier());
			assertEquals(AudioQualityTier.DIAMOND, reader.getHeader().audioTier());
			assertEquals(3, reader.getHeader().videoFrameCount());
			assertEquals(1, reader.getHeader().audioPacketCount());

			assertEquals(1, reader.findFrameIndexForTimestamp(60L));
			McavContainer.DecodedFrame downscaled = reader.readFrame(1, VideoQualityTier.COPPER);
			assertNotNull(downscaled);
			assertEquals(VideoQualityTier.COPPER.getWidth(), downscaled.width());
			assertEquals(VideoQualityTier.COPPER.getHeight(), downscaled.height());

			// 60fps frames at 0, 50, 100 ms limited to Copper 10fps (100ms min interval) -> skips 50ms frame
			List<Integer> limitedSeq = reader.getEffectiveFrameSequence(VideoQualityTier.COPPER);
			assertEquals(List.of(0, 2), limitedSeq);
		}
	}
}
