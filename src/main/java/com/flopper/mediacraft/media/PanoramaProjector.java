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
	 * Returns the center yaw for face index 0..3 so the stitched panorama spans
	 * [centerYaw - 180, centerYaw + 180] with centerYaw positioned at x = dstW / 2.
	 */
	public static float faceCenterYaw(float centerYaw, int faceIndex) {
		int f = faceIndex & 3;
		return centerYaw + (f * 90.0f - 135.0f);
	}

	/**
	 * Projects one 90-degree-horizontal perspective render into its corresponding quadrant
	 * of a cylindrical 360-degree panorama buffer using bilinear sampling.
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
		double vSpanRad = Math.toRadians(Math.min(72.0, vFovDeg * 0.92));

		for (int x = startX; x < endX; x++) {
			double frac = (x - startX + 0.5) / actualSliceW;
			double theta = (frac - 0.5) * (Math.PI * 0.5); // -45° .. +45°
			double tanTheta = Math.tan(theta);
			double cosTheta = Math.max(0.001, Math.cos(theta));
			double u = 0.5 + 0.5 * (tanTheta / tanHalfH);
			double fx = Math.max(0.0, Math.min(srcW - 1.0001, u * (srcW - 1)));
			int ix = (int) fx;
			double tx = fx - ix;
			int ix1 = Math.min(srcW - 1, ix + 1);

			for (int py = 0; py < dstH; py++) {
				double phi = (0.5 - (py + 0.5) / dstH) * vSpanRad;
				double v = 0.5 - 0.5 * ((Math.tan(phi) / cosTheta) / tanHalfV);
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
	 * Stamps subtle compass ticks at 0%, 25%, 50%, 75% (representing -180°, -90°, 0°, +90°)
	 * plus a blinking REC/LIVE indicator dot on the top-left edge.
	 */
	public static void stampPanoramaCompass(int[] pixels, int w, int h, boolean recording) {
		if (pixels == null || w < 16 || h < 16) {
			return;
		}
		int[] tickXs = {0, w / 4, w / 2, (w * 3) / 4};
		for (int tx : tickXs) {
			int color = (tx == w / 2) ? 0xFF55EEFF : 0xCCFFFFFF;
			int tickH = (tx == w / 2) ? 5 : 3;
			for (int y = 0; y < tickH && y < h; y++) {
				pixels[y * w + Math.min(w - 1, tx)] = color;
			}
		}
		boolean blink = ((System.currentTimeMillis() / 500L) % 2) == 0;
		if (blink) {
			int dotColor = recording ? 0xFFFF2222 : 0xFF44FF44;
			for (int y = 5; y < 11 && y < h; y++) {
				for (int x = 6; x < 12 && x < w; x++) {
					pixels[y * w + x] = dotColor;
				}
			}
		}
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
