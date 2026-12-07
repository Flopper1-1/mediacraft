package com.flopper.mediacraft.media;

import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.core.AudioQualityTier;
import io.github.jaredmdobson.concentus.OpusException;
import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.SampleBuffer;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Imports local .wav, .ogg, and .mp3 files into MediaCraft's 48 kHz Opus .mca container,
 * enforcing the 20-minute max duration and active disk-writer AudioQualityTier.
 */
public final class AudioFileImporter {
	public record DecodedPcm(short[] samples, int sampleRate, int channels) {
	}

	@FunctionalInterface
	public interface OggDecoder {
		DecodedPcm decode(byte[] oggBytes) throws IOException;
	}

	private static volatile OggDecoder oggDecoder = bytes -> {
		throw new IOException("OGG decoder not registered on this side");
	};

	private AudioFileImporter() {
	}

	public static void registerOggDecoder(OggDecoder decoder) {
		if (decoder != null) {
			oggDecoder = decoder;
		}
	}

	public static long importToMca(Path inputFile, Path outputMca, AudioQualityTier writeTier, AudioFilter filter)
			throws IOException, OpusException {
		return importToMca(inputFile, outputMca, writeTier, filter, OpusAudioCodec.MAX_DURATION_MS);
	}

	public static long importToMca(
			Path inputFile,
			Path outputMca,
			AudioQualityTier writeTier,
			AudioFilter filter,
			long maxDurationMs
	) throws IOException, OpusException {
		long effectiveMax = Math.min(OpusAudioCodec.MAX_DURATION_MS, Math.max(20L, maxDurationMs));
		DecodedPcm decoded = decodeFile(inputFile);
		short[] pcm48k = OpusAudioCodec.resampleTo48k(decoded.samples(), decoded.sampleRate(), decoded.channels());
		short[] targetPcm = OpusAudioCodec.convertChannels(pcm48k, decoded.channels(), writeTier.getChannels());
		if (filter != null && filter != AudioFilter.NONE && writeTier.canUseAudioFilter(filter)) {
			targetPcm = AudioFilterProcessor.process(targetPcm, writeTier.getChannels(), filter);
		}
		List<byte[]> packets = OpusAudioCodec.encodePcm(
				targetPcm,
				writeTier.getChannels(),
				writeTier,
				effectiveMax
		);
		long durationMs = OpusAudioCodec.computeDurationMs(packets.size());
		McaAudioContainer.write(outputMca, writeTier, packets, durationMs);
		return durationMs;
	}

	public static DecodedPcm decodeFile(Path inputFile) throws IOException {
		String name = inputFile.getFileName().toString().toLowerCase(Locale.ROOT);
		if (name.endsWith(".wav")) {
			return decodeWav(inputFile);
		}
		if (name.endsWith(".mp3")) {
			return decodeMp3(inputFile);
		}
		if (name.endsWith(".ogg")) {
			return oggDecoder.decode(Files.readAllBytes(inputFile));
		}
		throw new IOException("Unsupported audio format (supported: .wav, .ogg, .mp3): " + name);
	}

	private static DecodedPcm decodeWav(Path inputFile) throws IOException {
		try (AudioInputStream raw = AudioSystem.getAudioInputStream(inputFile.toFile())) {
			AudioFormat base = raw.getFormat();
			int channels = Math.min(2, Math.max(1, base.getChannels()));
			AudioFormat pcmFormat = new AudioFormat(
					AudioFormat.Encoding.PCM_SIGNED,
					base.getSampleRate(),
					16,
					channels,
					channels * 2,
					base.getSampleRate(),
					false
			);
			try (AudioInputStream converted = AudioSystem.getAudioInputStream(pcmFormat, raw)) {
				byte[] bytes = converted.readAllBytes();
				short[] samples = new short[bytes.length / 2];
				for (int i = 0; i < samples.length; i++) {
					int lo = bytes[i * 2] & 0xFF;
					int hi = bytes[i * 2 + 1];
					samples[i] = (short) ((hi << 8) | lo);
				}
				return new DecodedPcm(samples, Math.round(base.getSampleRate()), channels);
			}
		} catch (Exception e) {
			throw new IOException("Failed to decode WAV file: " + inputFile, e);
		}
	}

	private static DecodedPcm decodeMp3(Path inputFile) throws IOException {
		try (InputStream in = Files.newInputStream(inputFile)) {
			Bitstream bitstream = new Bitstream(in);
			Decoder decoder = new Decoder();
			ByteArrayOutputStream pcmBytes = new ByteArrayOutputStream();
			int sampleRate = 44100;
			int channels = 2;
			Header frameHeader;
			int maxSamplesLimit = (int) ((OpusAudioCodec.MAX_DURATION_MS / 1000L + 5L) * 48000L * 2L);
			int totalShorts = 0;
			while ((frameHeader = bitstream.readFrame()) != null) {
				SampleBuffer output = (SampleBuffer) decoder.decodeFrame(frameHeader, bitstream);
				sampleRate = output.getSampleFrequency();
				channels = Math.min(2, Math.max(1, output.getChannelCount()));
				short[] buf = output.getBuffer();
				int len = output.getBufferLength();
				for (int i = 0; i < len; i++) {
					short s = buf[i];
					pcmBytes.write(s & 0xFF);
					pcmBytes.write((s >>> 8) & 0xFF);
				}
				totalShorts += len;
				bitstream.closeFrame();
				if (totalShorts > maxSamplesLimit) {
					break;
				}
			}
			byte[] raw = pcmBytes.toByteArray();
			short[] samples = new short[raw.length / 2];
			for (int i = 0; i < samples.length; i++) {
				samples[i] = (short) ((raw[i * 2 + 1] << 8) | (raw[i * 2] & 0xFF));
			}
			return new DecodedPcm(samples, sampleRate, channels);
		} catch (Exception e) {
			throw new IOException("Failed to decode MP3 file: " + inputFile, e);
		}
	}
}
