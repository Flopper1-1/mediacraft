package com.flopper.mediacraft.media;

/**
 * Cylindrical 360-degree panorama projector stitching four 90-degree-horizontal perspective
 * camera renders into a seamless ultrawide panoramic framebuffer.
 */
public final class PanoramaProjector {
	public static final int PANO_W = 384;
	public static final int PANO_H = 144;
	public static final int FACE_COUNT = 4;

	private PanoramaProjector() {
	}

	/**
	 * Computes the exact vertical FOV in degrees required for a 90-degree horizontal FOV
	 * at the given viewport aspect ratio (width / height).
	 */
	public static float computeVerticalFovFor90DegHorizontal(double aspectRatio) {
		double safeAspect = Math.max(0.5, Math.min(4.0, aspectRatio));
		double vFovDeg = Math.toDegrees(2.0 * Math.atan(1.0 / safeAspect));
		return (float) Math.max(45.0, Math.min(120.0, vFovDeg));
	}

	/**
	 * Computes the vertical FOV in degrees required so a face tilted by {@code pitchDeg}
	 * still covers a full 90-degree horizontal azimuth slice at every corner without clipping.
	 */
	public static float computeVerticalFovForPanoFace(double aspectRatio, float pitchDeg) {
		double safeAspect = Math.max(0.5, Math.min(4.0, aspectRatio));
		double pitchRad = Math.toRadians(Math.max(-35.0, Math.min(35.0, pitchDeg)));
		double sinP = Math.abs(Math.sin(pitchRad));
		double cosP = Math.cos(pitchRad);
		double margin = (sinP > 1e-4) ? 1.03 : 1.0;
		double tanHalfV = (cosP * margin) / Math.max(0.25, safeAspect - sinP);
		double vFovDeg = Math.toDegrees(2.0 * Math.atan(tanHalfV));
		return (float) Math.max(45.0, Math.min(120.0, vFovDeg));
	}

	/**
	 * Returns the center yaw for face index 0..3 so the stitched panorama spans
	 * [centerYaw - 180, centerYaw + 180] with centerYaw positioned at x = dstW / 2.
	 */
	public static float faceCenterYaw(float centerYaw, int faceIndex) {
		int f = faceIndex & 3;
		return centerYaw + (f * 90.0f - 135.0f);
	}

	/**
	 * Projects one 90-degree-horizontal perspective render (pitch = 0°) into its corresponding
	 * quadrant of a cylindrical 360-degree panorama buffer using bilinear sampling.
	 */
	public static void projectFaceIntoPanorama(
			int[] srcArgb,
			int srcW,
			int srcH,
			float vFovDeg,
			int faceIndex,
			int[] dstPano,
			int dstW,
			int dstH
	) {
		projectFaceIntoPanorama(srcArgb, srcW, srcH, vFovDeg, faceIndex, 0.0f, dstPano, dstW, dstH);
	}

	/**
	 * Projects one perspective render captured at {@code facePitchDeg} (Minecraft pitch convention:
	 * negative looks up, positive looks down) into its corresponding quadrant of a cylindrical
	 * 360-degree panorama buffer using bilinear sampling, un-rotating each cylindrical world ray
	 * into the face's tilted camera frame so vertical pillars remain straight and seams stay aligned.
	 */
	public static void projectFaceIntoPanorama(
			int[] srcArgb,
			int srcW,
			int srcH,
			float vFovDeg,
			int faceIndex,
			float facePitchDeg,
			int[] dstPano,
			int dstW,
			int dstH
	) {
		if (srcArgb == null || dstPano == null || srcW <= 0 || srcH <= 0 || dstW < FACE_COUNT || dstH <= 0) {
			return;
		}
		int f = faceIndex & 3;
		int sliceW = dstW / FACE_COUNT;
		int startX = f * sliceW;
		int endX = (f == FACE_COUNT - 1) ? dstW : (startX + sliceW);
		int actualSliceW = Math.max(1, endX - startX);

		double aspect = (double) srcW / Math.max(1, srcH);
		double tanHalfV = Math.tan(Math.toRadians(Math.max(20.0, Math.min(140.0, vFovDeg)) * 0.5));
		double tanHalfH = aspect * tanHalfV;
		double pitchRad = Math.toRadians(Math.max(-35.0, Math.min(35.0, facePitchDeg)));
		double sinP = Math.sin(pitchRad);
		double cosP = Math.cos(pitchRad);
		double vSpanRad = Math.toRadians(Math.min(72.0, vFovDeg * 0.92));
		if (Math.abs(sinP) > 1e-4) {
			// Keep vertical span within corner frustum bounds when pitched to prevent edge stretching.
			double cornerSpan = 2.0 * Math.atan(tanHalfV * 0.70710678);
			vSpanRad = Math.min(vSpanRad, cornerSpan);
		}

		for (int x = startX; x < endX; x++) {
			double frac = (x - startX + 0.5) / actualSliceW;
			double theta = (frac - 0.5) * (Math.PI * 0.5); // -45° .. +45°
			double sinTheta = Math.sin(theta);
			double cosTheta = Math.cos(theta);

			for (int py = 0; py < dstH; py++) {
				// World elevation shifted so negative MC pitch (looking up) raises the panorama window.
				double phi = (0.5 - (py + 0.5) / dstH) * vSpanRad - pitchRad;
				double sinPhi = Math.sin(phi);
				double cosPhi = Math.cos(phi);

				// Ray in face-yaw-aligned world frame (+X = right, +Y = up, +Z = face forward)
				double rx = sinTheta * cosPhi;
				double ry = sinPhi;
				double rz = cosTheta * cosPhi;

				// Un-rotate into tilted camera frame:
				// forward = (0, -sinP, cosP), up = (0, cosP, sinP), right = (1, 0, 0)
				double yCam = ry * cosP + rz * sinP;
				double zCam = Math.max(0.001, -ry * sinP + rz * cosP);

				double u = 0.5 + 0.5 * ((rx / zCam) / tanHalfH);
				double v = 0.5 - 0.5 * ((yCam / zCam) / tanHalfV);

				double fx = Math.max(0.0, Math.min(srcW - 1.0001, u * (srcW - 1)));
				int ix = (int) fx;
				double tx = fx - ix;
				int ix1 = Math.min(srcW - 1, ix + 1);

				double fy = Math.max(0.0, Math.min(srcH - 1.0001, v * (srcH - 1)));
				int iy = (int) fy;
				double ty = fy - iy;
				int iy1 = Math.min(srcH - 1, iy + 1);

				int c00 = srcArgb[iy * srcW + ix];
				int c10 = srcArgb[iy * srcW + ix1];
				int c01 = srcArgb[iy1 * srcW + ix];
				int c11 = srcArgb[iy1 * srcW + ix1];

				dstPano[py * dstW + x] = bilerpArgb(c00, c10, c01, c11, tx, ty);
			}
		}
	}

	/**
	 * Stamps high-contrast compass ticks at 0%, 25%, 50%, 75% (representing -180°, -90°, 0°, +90°)
	 * with dark backing plus a labeled REC/LIVE status pill in the top-left corner.
	 */
	public static void stampPanoramaCompass(int[] pixels, int w, int h, boolean recording) {
		if (pixels == null || w < 16 || h < 16) {
			return;
		}
		int[] tickXs = {0, w / 4, w / 2, (w * 3) / 4};
		int backingColor = 0xC80A0D12;
		for (int tx : tickXs) {
			boolean center = (tx == w / 2);
			int color = center ? 0xFF55EEFF : 0xFFFFFFFF;
			int tickH = center ? 7 : 5;
			int backH = Math.min(h, tickH + 1);
			for (int y = 0; y < backH; y++) {
				for (int dx = -1; dx <= 1; dx++) {
					int px = tx + dx;
					if (px >= 0 && px < w) {
						blendPixel(pixels, y * w + px, backingColor);
					}
				}
			}
			int cx = Math.min(w - 1, Math.max(0, tx));
			for (int y = 0; y < tickH && y < h; y++) {
				pixels[y * w + cx] = color;
			}
		}
		stampStatusBadge(pixels, w, h, recording, 6, 8);
	}

	/**
	 * Stamps a compact dark-backed status pill containing a blinking indicator dot and crisp
	 * 3x5 pixel text ("LIVE" or "REC") so the overlay remains legible over any sky or room tone.
	 */
	public static void stampStatusBadge(int[] pixels, int w, int h, boolean recording, int originX, int originY) {
		if (pixels == null || w < 32 || h < 16) {
			return;
		}
		String label = recording ? "REC" : "LIVE";
		int textW = label.length() * 4 - 1;
		int pillW = 1 + 2 + 3 + 2 + textW + 2 + 1; // border + pad + dot + gap + text + pad + border
		int pillH = 9;
		int x0 = Math.max(0, Math.min(w - pillW, originX));
		int y0 = Math.max(0, Math.min(h - pillH, originY));

		int borderColor = 0xE606080C;
		int fillColor = 0xD810141C;
		for (int dy = 0; dy < pillH; dy++) {
			int py = y0 + dy;
			if (py >= h) break;
			for (int dx = 0; dx < pillW; dx++) {
				int px = x0 + dx;
				if (px >= w) break;
				boolean isCorner = (dx == 0 || dx == pillW - 1) && (dy == 0 || dy == pillH - 1);
				if (isCorner) continue;
				boolean isBorder = dx == 0 || dx == pillW - 1 || dy == 0 || dy == pillH - 1;
				blendPixel(pixels, py * w + px, isBorder ? borderColor : fillColor);
			}
		}

		boolean blink = ((System.currentTimeMillis() / 500L) % 2) == 0;
		int dotColor = recording
				? (blink ? 0xFFFF3333 : 0xFF702424)
				: (blink ? 0xFF33EE55 : 0xFF1E5C2E);
		for (int dy = 3; dy < 6; dy++) {
			for (int dx = 3; dx < 6; dx++) {
				pixels[(y0 + dy) * w + (x0 + dx)] = dotColor;
			}
		}

		int textColor = recording ? 0xFFFFDDDD : 0xFFF2F6FA;
		int cursorX = x0 + 8;
		int textY = y0 + 2;
		for (int i = 0; i < label.length(); i++) {
			int[] glyph = glyph3x5(label.charAt(i));
			for (int row = 0; row < 5; row++) {
				int bits = glyph[row];
				for (int col = 0; col < 3; col++) {
					if ((bits & (1 << (2 - col))) != 0) {
						pixels[(textY + row) * w + (cursorX + col)] = textColor;
					}
				}
			}
			cursorX += 4;
		}
	}

	private static int[] glyph3x5(char ch) {
		return switch (ch) {
			case 'L' -> new int[]{0b100, 0b100, 0b100, 0b100, 0b111};
			case 'I' -> new int[]{0b111, 0b010, 0b010, 0b010, 0b111};
			case 'V' -> new int[]{0b101, 0b101, 0b101, 0b101, 0b010};
			case 'E' -> new int[]{0b111, 0b100, 0b110, 0b100, 0b111};
			case 'R' -> new int[]{0b110, 0b101, 0b110, 0b101, 0b101};
			case 'C' -> new int[]{0b011, 0b100, 0b100, 0b100, 0b011};
			default -> new int[]{0, 0, 0, 0, 0};
		};
	}

	private static void blendPixel(int[] pixels, int idx, int srcArgb) {
		int a = (srcArgb >>> 24) & 0xFF;
		if (a == 0) return;
		if (a == 255) {
			pixels[idx] = srcArgb;
			return;
		}
		int dst = pixels[idx];
		int invA = 255 - a;
		int r = (((srcArgb >>> 16) & 0xFF) * a + ((dst >>> 16) & 0xFF) * invA) / 255;
		int g = (((srcArgb >>> 8) & 0xFF) * a + ((dst >>> 8) & 0xFF) * invA) / 255;
		int b = ((srcArgb & 0xFF) * a + (dst & 0xFF) * invA) / 255;
		pixels[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
	}

	private static int bilerpArgb(int c00, int c10, int c01, int c11, double tx, double ty) {
		double w00 = (1.0 - tx) * (1.0 - ty);
		double w10 = tx * (1.0 - ty);
		double w01 = (1.0 - tx) * ty;
		double w11 = tx * ty;
		int r = (int) Math.round(((c00 >>> 16) & 0xFF) * w00 + ((c10 >>> 16) & 0xFF) * w10
				+ ((c01 >>> 16) & 0xFF) * w01 + ((c11 >>> 16) & 0xFF) * w11);
		int g = (int) Math.round(((c00 >>> 8) & 0xFF) * w00 + ((c10 >>> 8) & 0xFF) * w10
				+ ((c01 >>> 8) & 0xFF) * w01 + ((c11 >>> 8) & 0xFF) * w11);
		int b = (int) Math.round((c00 & 0xFF) * w00 + (c10 & 0xFF) * w10
				+ (c01 & 0xFF) * w01 + (c11 & 0xFF) * w11);
		return 0xFF000000 | (Math.min(255, Math.max(0, r)) << 16)
				| (Math.min(255, Math.max(0, g)) << 8)
				| Math.min(255, Math.max(0, b));
	}
}
