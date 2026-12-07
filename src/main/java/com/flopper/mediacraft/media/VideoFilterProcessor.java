package com.flopper.mediacraft.media;

import com.flopper.mediacraft.core.VideoFilter;

/**
 * Pure-Java ARGB frame filter processor supporting Diamond (tier 1) & Netherite (tier 2) filters
 * plus Netherite brightness/contrast/saturation grading sliders.
 */
public final class VideoFilterProcessor {
	private VideoFilterProcessor() {
	}

	public static int[] apply(
			int[] srcArgb,
			int width,
			int height,
			VideoFilter filter,
			float brightness,
			float contrast,
			float saturation,
			boolean allowColorSliders,
			int frameIndex
	) {
		int[] out = new int[srcArgb.length];
		System.arraycopy(srcArgb, 0, out, 0, srcArgb.length);

		if (filter != null && filter != VideoFilter.NONE) {
			switch (filter) {
				case GRAYSCALE -> applyGrayscale(out);
				case SEPIA -> applySepia(out);
				case INVERT -> applyInvert(out);
				case VIGNETTE -> applyVignette(out, width, height);
				case HIGH_CONTRAST -> applyContrastScale(out, 1.55f);
				case WARM_TONE -> applyChannelBias(out, 26, 8, -22);
				case COOL_TONE -> applyChannelBias(out, -20, 4, 28);
				case VHS_SCANLINES -> applyVhsScanlines(out, width, height, frameIndex);
				case PIXELATE -> applyPixelate(out, width, height, Math.max(4, width / 96));
				case CHROMATIC_ABERRATION -> applyChromaticAberration(out, width, height, Math.max(2, width / 220));
				case FILM_GRAIN -> applyFilmGrain(out, frameIndex);
				case NIGHT_VISION -> applyNightVision(out);
				case THERMAL -> applyThermal(out);
				case POSTERIZE -> applyPosterize(out, 4);
				default -> {
				}
			}
		}

		if (allowColorSliders && (brightness != 0f || contrast != 1f || saturation != 1f)) {
			applyColorGrading(out, brightness, contrast, saturation);
		}
		return out;
	}

	private static void applyGrayscale(int[] pixels) {
		for (int i = 0; i < pixels.length; i++) {
			int p = pixels[i];
			int a = p & 0xFF000000;
			int r = (p >>> 16) & 0xFF;
			int g = (p >>> 8) & 0xFF;
			int b = p & 0xFF;
			int l = (r * 77 + g * 150 + b * 29) >>> 8;
			pixels[i] = a | (l << 16) | (l << 8) | l;
		}
	}

	private static void applySepia(int[] pixels) {
		for (int i = 0; i < pixels.length; i++) {
			int p = pixels[i];
			int a = p & 0xFF000000;
			int r = (p >>> 16) & 0xFF;
			int g = (p >>> 8) & 0xFF;
			int b = p & 0xFF;
			int nr = clampByte((int) (0.393 * r + 0.769 * g + 0.189 * b));
			int ng = clampByte((int) (0.349 * r + 0.686 * g + 0.168 * b));
			int nb = clampByte((int) (0.272 * r + 0.534 * g + 0.131 * b));
			pixels[i] = a | (nr << 16) | (ng << 8) | nb;
		}
	}

	private static void applyInvert(int[] pixels) {
		for (int i = 0; i < pixels.length; i++) {
			int p = pixels[i];
			pixels[i] = (p & 0xFF000000) | (~p & 0x00FFFFFF);
		}
	}

	private static void applyVignette(int[] pixels, int width, int height) {
		double cx = width * 0.5;
		double cy = height * 0.5;
		double maxDistSq = cx * cx + cy * cy;
		for (int y = 0; y < height; y++) {
			double dy = y - cy;
			for (int x = 0; x < width; x++) {
				double dx = x - cx;
				double normSq = (dx * dx + dy * dy) / maxDistSq;
				double factor = Math.max(0.22, 1.0 - normSq * 0.78);
				int idx = y * width + x;
				int p = pixels[idx];
				int r = (int) (((p >>> 16) & 0xFF) * factor);
				int g = (int) (((p >>> 8) & 0xFF) * factor);
				int b = (int) ((p & 0xFF) * factor);
				pixels[idx] = (p & 0xFF000000) | (r << 16) | (g << 8) | b;
			}
		}
	}

	private static void applyContrastScale(int[] pixels, float factor) {
		for (int i = 0; i < pixels.length; i++) {
			int p = pixels[i];
			int r = clampByte((int) (((((p >>> 16) & 0xFF) - 128) * factor) + 128));
			int g = clampByte((int) (((((p >>> 8) & 0xFF) - 128) * factor) + 128));
			int b = clampByte((int) ((((p & 0xFF) - 128) * factor) + 128));
			pixels[i] = (p & 0xFF000000) | (r << 16) | (g << 8) | b;
		}
	}

	private static void applyChannelBias(int[] pixels, int dr, int dg, int db) {
		for (int i = 0; i < pixels.length; i++) {
			int p = pixels[i];
			int r = clampByte(((p >>> 16) & 0xFF) + dr);
			int g = clampByte(((p >>> 8) & 0xFF) + dg);
			int b = clampByte((p & 0xFF) + db);
			pixels[i] = (p & 0xFF000000) | (r << 16) | (g << 8) | b;
		}
	}

	private static void applyVhsScanlines(int[] pixels, int width, int height, int frameIndex) {
		int jitter = (frameIndex % 5 == 0) ? 2 : 0;
		for (int y = 0; y < height; y++) {
			boolean scanline = (y % 3 == 0);
			for (int x = 0; x < width; x++) {
				int sx = Math.min(width - 1, x + jitter);
				int p = pixels[y * width + sx];
				int r = (p >>> 16) & 0xFF;
				int g = (p >>> 8) & 0xFF;
				int b = p & 0xFF;
				if (scanline) {
					r = (r * 65) / 100;
					g = (g * 65) / 100;
					b = (b * 75) / 100;
				}
				pixels[y * width + x] = (p & 0xFF000000) | (r << 16) | (g << 8) | b;
			}
		}
	}

	private static void applyPixelate(int[] pixels, int width, int height, int blockSize) {
		for (int by = 0; by < height; by += blockSize) {
			for (int bx = 0; bx < width; bx += blockSize) {
				int sample = pixels[Math.min(height - 1, by + blockSize / 2) * width + Math.min(width - 1, bx + blockSize / 2)];
				int yMax = Math.min(height, by + blockSize);
				int xMax = Math.min(width, bx + blockSize);
				for (int y = by; y < yMax; y++) {
					for (int x = bx; x < xMax; x++) {
						pixels[y * width + x] = sample;
					}
				}
			}
		}
	}

	private static void applyChromaticAberration(int[] pixels, int width, int height, int shift) {
		int[] copy = pixels.clone();
		for (int y = 0; y < height; y++) {
			int row = y * width;
			for (int x = 0; x < width; x++) {
				int rx = Math.max(0, x - shift);
				int bx = Math.min(width - 1, x + shift);
				int a = copy[row + x] & 0xFF000000;
				int r = (copy[row + rx] >>> 16) & 0xFF;
				int g = (copy[row + x] >>> 8) & 0xFF;
				int b = copy[row + bx] & 0xFF;
				pixels[row + x] = a | (r << 16) | (g << 8) | b;
			}
		}
	}

	private static void applyFilmGrain(int[] pixels, int frameIndex) {
		int state = 0x9E3779B9 ^ (frameIndex * 747796405);
		for (int i = 0; i < pixels.length; i++) {
			state = state * 1664525 + 1013904223;
			int grain = ((state >> 24) & 0x1F) - 16;
			int p = pixels[i];
			int r = clampByte(((p >>> 16) & 0xFF) + grain);
			int g = clampByte(((p >>> 8) & 0xFF) + grain);
			int b = clampByte((p & 0xFF) + grain);
			pixels[i] = (p & 0xFF000000) | (r << 16) | (g << 8) | b;
		}
	}

	private static void applyNightVision(int[] pixels) {
		for (int i = 0; i < pixels.length; i++) {
			int p = pixels[i];
			int r = (p >>> 16) & 0xFF;
			int g = (p >>> 8) & 0xFF;
			int b = p & 0xFF;
			int l = (r * 77 + g * 150 + b * 29) >>> 8;
			int nr = clampByte(l / 4);
			int ng = clampByte((int) Math.min(255, l * 1.45 + 24));
			int nb = clampByte(l / 3);
			pixels[i] = (p & 0xFF000000) | (nr << 16) | (ng << 8) | nb;
		}
	}

	private static void applyThermal(int[] pixels) {
		for (int i = 0; i < pixels.length; i++) {
			int p = pixels[i];
			int l = (((p >>> 16) & 0xFF) * 77 + ((p >>> 8) & 0xFF) * 150 + (p & 0xFF) * 29) >>> 8;
			int r, g, b;
			if (l < 85) {
				r = 0;
				g = l;
				b = clampByte(l * 3);
			} else if (l < 170) {
				int t = l - 85;
				r = clampByte(t * 3);
				g = clampByte(85 - t);
				b = clampByte(255 - t * 3);
			} else {
				int t = l - 170;
				r = 255;
				g = clampByte(t * 3);
				b = clampByte(t * 2);
			}
			pixels[i] = (p & 0xFF000000) | (r << 16) | (g << 8) | b;
		}
	}

	private static void applyPosterize(int[] pixels, int levels) {
		int step = Math.max(1, 255 / Math.max(2, levels - 1));
		for (int i = 0; i < pixels.length; i++) {
			int p = pixels[i];
			int r = clampByte((((p >>> 16) & 0xFF) / step) * step);
			int g = clampByte((((p >>> 8) & 0xFF) / step) * step);
			int b = clampByte(((p & 0xFF) / step) * step);
			pixels[i] = (p & 0xFF000000) | (r << 16) | (g << 8) | b;
		}
	}

	private static void applyColorGrading(int[] pixels, float brightness, float contrast, float saturation) {
		int brightOffset = Math.round(brightness * 128.0f);
		for (int i = 0; i < pixels.length; i++) {
			int p = pixels[i];
			float r = (((p >>> 16) & 0xFF) - 128.0f) * contrast + 128.0f + brightOffset;
			float g = (((p >>> 8) & 0xFF) - 128.0f) * contrast + 128.0f + brightOffset;
			float b = ((p & 0xFF) - 128.0f) * contrast + 128.0f + brightOffset;
			float lum = 0.299f * r + 0.587f * g + 0.114f * b;
			r = lum + (r - lum) * saturation;
			g = lum + (g - lum) * saturation;
			b = lum + (b - lum) * saturation;
			pixels[i] = (p & 0xFF000000)
					| (clampByte(Math.round(r)) << 16)
					| (clampByte(Math.round(g)) << 8)
					| clampByte(Math.round(b));
		}
	}

	private static int clampByte(int v) {
		return v < 0 ? 0 : (Math.min(v, 255));
	}
}
