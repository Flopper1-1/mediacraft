package com.flopper.mediacraft.client.compat;

import net.fabricmc.loader.api.FabricLoader;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Runtime reflection bridge to Iris Shaders so MediaCraft avoids shadow-pass overlay glitches
 * AND completely isolates offscreen Security Camera 3D captures from Iris's main-frame
 * timers, smoothed uniforms, camera tracking, persistent colortex/GlImage textures, and SSBOs.
 */
public final class IrisCompat {
	private static final boolean IRIS_LOADED = FabricLoader.getInstance().isModLoaded("iris");
	private static final long MAX_SSBO_BACKUP_BYTES = 64L * 1024L * 1024L;

	private static volatile boolean initialized = false;
	private static volatile Object irisApiInstance = null;
	private static volatile Method isShaderPackInUseMethod = null;
	private static volatile Method isRenderingShadowPassMethod = null;

	// Reflection handles for isolated secondary camera captures
	private static volatile boolean isolationReflectInit = false;
	private static volatile boolean isolationReflectReady = false;
	private static volatile Method getPipelineManagerMethod = null;
	private static volatile Method getPipelineNullableMethod = null;
	private static volatile Class<?> irisRenderingPipelineClass = null;

	private static volatile Object frameCounterInstance = null;
	private static volatile Field frameCounterCountField = null;
	private static volatile Object timerInstance = null;
	private static volatile Field timerFrameTimeCounterField = null;
	private static volatile Field timerLastFrameTimeField = null;
	private static volatile Field timerLastStartTimeField = null;

	private static volatile Object capturedStateInstance = null;
	private static volatile Field csGbufferModelViewField = null;
	private static volatile Field csGbufferProjectionField = null;
	private static volatile Field csFogColorField = null;
	private static volatile Field csFogDensityField = null;
	private static volatile Field csDarknessField = null;
	private static volatile Field csTickDeltaField = null;
	private static volatile Field csRealTickDeltaField = null;
	private static volatile Field csCloudTimeField = null;

	// Per-pipeline cached handles (rebuilt automatically whenever Iris recreates the pipeline)
	private static Object cachedPipeline = null;
	private static final List<Object> cachedPreviousTrackers = new ArrayList<>();
	private static Field prevTrackerMatrixField = null;
	private static final List<Object> cachedSmoothedFloats = new ArrayList<>();
	private static Field smoothedAccField = null;
	private static Field smoothedInitField = null;

	private static Object cachedCameraPosTracker = null;
	private static Field cptShiftField = null;
	private static Field cptPrevPosField = null;
	private static Field cptCurrPosField = null;
	private static Field cptPrevUnshiftedField = null;
	private static Field cptCurrUnshiftedField = null;

	// Persistent render target textures & SSBO backups keyed by Iris GPU handle ID
	private static final Map<Integer, BackupTexture> BACKUP_TEXTURES = new java.util.HashMap<>();
	private static final Map<Integer, BackupSsbo> BACKUP_SSBOS = new java.util.HashMap<>();

	private static final class BackupTexture {
		int texId;
		int width;
		int height;
		int internalFormat;
	}

	private static final class BackupSsbo {
		int bufId;
		long size;
	}

	private IrisCompat() {
	}

	private static void ensureInit() {
		if (initialized || !IRIS_LOADED) {
			return;
		}
		initialized = true;
		try {
			Class<?> apiClass = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
			Method getInstance = apiClass.getMethod("getInstance");
			irisApiInstance = getInstance.invoke(null);
			if (irisApiInstance != null) {
				isShaderPackInUseMethod = apiClass.getMethod("isShaderPackInUse");
				isRenderingShadowPassMethod = apiClass.getMethod("isRenderingShadowPass");
			}
		} catch (Throwable ignored) {
			irisApiInstance = null;
		}
	}

	public static boolean isShaderPackInUse() {
		if (!IRIS_LOADED) {
			return false;
		}
		ensureInit();
		if (irisApiInstance != null && isShaderPackInUseMethod != null) {
			try {
				return Boolean.TRUE.equals(isShaderPackInUseMethod.invoke(irisApiInstance));
			} catch (Throwable ignored) {
			}
		}
		return false;
	}

	public static boolean isRenderingShadowPass() {
		if (!IRIS_LOADED) {
			return false;
		}
		ensureInit();
		if (irisApiInstance != null && isRenderingShadowPassMethod != null) {
			try {
				return Boolean.TRUE.equals(isRenderingShadowPassMethod.invoke(irisApiInstance));
			} catch (Throwable ignored) {
			}
		}
		return false;
	}

	private static void ensureIsolationReflectInit() {
		if (isolationReflectInit || !IRIS_LOADED) {
			return;
		}
		isolationReflectInit = true;
		try {
			Class<?> irisClass = Class.forName("net.irisshaders.iris.Iris");
			getPipelineManagerMethod = irisClass.getMethod("getPipelineManager");
			Class<?> pmClass = Class.forName("net.irisshaders.iris.pipeline.PipelineManager");
			getPipelineNullableMethod = pmClass.getMethod("getPipelineNullable");
			irisRenderingPipelineClass = Class.forName("net.irisshaders.iris.pipeline.IrisRenderingPipeline");

			Class<?> sysTimeClass = Class.forName("net.irisshaders.iris.uniforms.SystemTimeUniforms");
			frameCounterInstance = getFieldValue(sysTimeClass, null, "COUNTER");
			if (frameCounterInstance != null) {
				frameCounterCountField = findField(frameCounterInstance.getClass(), "count");
			}
			timerInstance = getFieldValue(sysTimeClass, null, "TIMER");
			if (timerInstance != null) {
				Class<?> tc = timerInstance.getClass();
				timerFrameTimeCounterField = findField(tc, "frameTimeCounter");
				timerLastFrameTimeField = findField(tc, "lastFrameTime");
				timerLastStartTimeField = findField(tc, "lastStartTime");
			}

			Class<?> csClass = Class.forName("net.irisshaders.iris.uniforms.CapturedRenderingState");
			capturedStateInstance = getFieldValue(csClass, null, "INSTANCE");
			if (capturedStateInstance != null) {
				csGbufferModelViewField = findField(csClass, "gbufferModelView");
				csGbufferProjectionField = findField(csClass, "gbufferProjection");
				csFogColorField = findField(csClass, "fogColor");
				csFogDensityField = findField(csClass, "fogDensity");
				csDarknessField = findField(csClass, "darknessLightFactor");
				csTickDeltaField = findField(csClass, "tickDelta");
				csRealTickDeltaField = findField(csClass, "realTickDelta");
				csCloudTimeField = findField(csClass, "cloudTime");
			}
			isolationReflectReady = true;
		} catch (Throwable ignored) {
			isolationReflectReady = false;
		}
	}

	/**
	 * Snapshots Iris's timers, frame counter, captured camera/projection matrices,
	 * previous-frame temporal state, smoothed floats, camera position tracker,
	 * persistent (clear=false) colortex/GlImage textures, and SSBOs before an offscreen
	 * Security Camera render, restoring everything on close.
	 * Returns {@code null} when no Iris shader pipeline is active.
	 */
	public static AutoCloseable beginIsolatedCapture() {
		if (!IRIS_LOADED || !isShaderPackInUse()) {
			return null;
		}
		ensureIsolationReflectInit();
		if (!isolationReflectReady || getPipelineManagerMethod == null || getPipelineNullableMethod == null) {
			return null;
		}
		try {
			Object pm = getPipelineManagerMethod.invoke(null);
			Object pipeline = pm != null ? getPipelineNullableMethod.invoke(pm) : null;
			if (pipeline == null || !irisRenderingPipelineClass.isInstance(pipeline)) {
				return null;
			}
			if (pipeline != cachedPipeline) {
				rebuildPipelineCache(pipeline);
			}
			return new IsolationScope(pipeline);
		} catch (Throwable ignored) {
			return null;
		}
	}

	/**
	 * Deletes cached GL backup textures and SSBOs owned by Iris isolation (call on level unload or pipeline swap).
	 */
	public static void releaseBackupTextures() {
		cachedPipeline = null;
		cachedPreviousTrackers.clear();
		cachedSmoothedFloats.clear();
		cachedCameraPosTracker = null;
		if (!BACKUP_TEXTURES.isEmpty()) {
			for (BackupTexture bt : BACKUP_TEXTURES.values()) {
				if (bt.texId > 0) {
					try {
						GL11C.glDeleteTextures(bt.texId);
					} catch (Throwable ignored) {
					}
				}
			}
			BACKUP_TEXTURES.clear();
		}
		if (!BACKUP_SSBOS.isEmpty()) {
			for (BackupSsbo bs : BACKUP_SSBOS.values()) {
				if (bs.bufId > 0) {
					try {
						GL15C.glDeleteBuffers(bs.bufId);
					} catch (Throwable ignored) {
					}
				}
			}
			BACKUP_SSBOS.clear();
		}
	}

	private static void rebuildPipelineCache(Object pipeline) {
		releaseBackupTextures();
		cachedPipeline = pipeline;

		// 1. Discover CameraPositionTracker and SmoothedFloat instances via updateNotifier.listeners
		Set<Object> seenSmoothed = Collections.newSetFromMap(new IdentityHashMap<>());
		try {
			Object notifier = getFieldValue(pipeline.getClass(), pipeline, "updateNotifier");
			if (notifier != null) {
				Object listenersObj = getFieldValue(notifier.getClass(), notifier, "listeners");
				if (listenersObj instanceof List<?> listeners) {
					for (Object listener : listeners) {
						if (listener == null) continue;
						for (Field f : listener.getClass().getDeclaredFields()) {
							f.setAccessible(true);
							Object candidate = f.get(listener);
							if (candidate == null) continue;
							String cname = candidate.getClass().getName();
							if (cachedCameraPosTracker == null && cname.endsWith("CameraUniforms$CameraPositionTracker")) {
								cachedCameraPosTracker = candidate;
								Class<?> cptClass = candidate.getClass();
								cptShiftField = findField(cptClass, "shift");
								cptPrevPosField = findField(cptClass, "previousCameraPosition");
								cptCurrPosField = findField(cptClass, "currentCameraPosition");
								cptPrevUnshiftedField = findField(cptClass, "previousCameraPositionUnshifted");
								cptCurrUnshiftedField = findField(cptClass, "currentCameraPositionUnshifted");
							} else if (cname.endsWith(".SmoothedFloat")) {
								seenSmoothed.add(candidate);
							} else if (cname.endsWith(".SmoothedVec2f")) {
								Object sx = getFieldValue(candidate.getClass(), candidate, "x");
								Object sy = getFieldValue(candidate.getClass(), candidate, "y");
								if (sx != null && sx.getClass().getName().endsWith(".SmoothedFloat")) seenSmoothed.add(sx);
								if (sy != null && sy.getClass().getName().endsWith(".SmoothedFloat")) seenSmoothed.add(sy);
							}
						}
					}
				}
			}
			cachedSmoothedFloats.addAll(seenSmoothed);
			if (!cachedSmoothedFloats.isEmpty()) {
				Class<?> sfCls = cachedSmoothedFloats.get(0).getClass();
				smoothedAccField = findField(sfCls, "accumulator");
				smoothedInitField = findField(sfCls, "hasInitialValue");
			}
		} catch (Throwable ignored) {
		}

		// 2. Discover all MatrixUniforms$Previous instances across shaderMap & composite/final passes
		try {
			Set<Object> seenPrevious = Collections.newSetFromMap(new IdentityHashMap<>());
			Object shaderMap = getFieldValue(pipeline.getClass(), pipeline, "shaderMap");
			if (shaderMap != null) {
				Object shadersObj = getFieldValue(shaderMap.getClass(), shaderMap, "shaders");
				if (shadersObj instanceof Object[] shaders) {
					for (Object shader : shaders) {
						collectFromUniformHolder(shader, seenPrevious);
					}
				}
			}
			for (String rendererField : List.of("beginRenderer", "prepareRenderer", "deferredRenderer", "compositeRenderer")) {
				Object compRenderer = getFieldValue(pipeline.getClass(), pipeline, rendererField);
				if (compRenderer != null) {
					Object passesObj = getFieldValue(compRenderer.getClass(), compRenderer, "passes");
					if (passesObj instanceof List<?> passes) {
						for (Object pass : passes) {
							collectFromPass(pass, seenPrevious);
						}
					}
				}
			}
			Object finalRenderer = getFieldValue(pipeline.getClass(), pipeline, "finalPassRenderer");
			if (finalRenderer != null) {
				Object finalPass = getFieldValue(finalRenderer.getClass(), finalRenderer, "finalPass");
				collectFromPass(finalPass, seenPrevious);
				Object swapPassesObj = getFieldValue(finalRenderer.getClass(), finalRenderer, "swapPasses");
				if (swapPassesObj instanceof List<?> swapPasses) {
					for (Object sp : swapPasses) {
						collectFromPass(sp, seenPrevious);
					}
				}
			}
			cachedPreviousTrackers.addAll(seenPrevious);
			if (!cachedPreviousTrackers.isEmpty()) {
				prevTrackerMatrixField = findField(cachedPreviousTrackers.get(0).getClass(), "previous");
			}
		} catch (Throwable ignored) {
		}
	}

	private static void collectFromPass(Object pass, Set<Object> seenPrevious) {
		if (pass == null) return;
		collectFromUniformHolder(getFieldValue(pass.getClass(), pass, "program"), seenPrevious);
		Object computesObj = getFieldValue(pass.getClass(), pass, "computes");
		if (computesObj instanceof Object[] computes) {
			for (Object compute : computes) {
				collectFromUniformHolder(compute, seenPrevious);
			}
		}
	}

	private static void collectFromUniformHolder(Object holder, Set<Object> seenPrevious) {
		if (holder == null) return;
		Object programUniforms = getFieldValue(holder.getClass(), holder, "uniforms");
		if (programUniforms == null) return;
		Object perFrameObj = getFieldValue(programUniforms.getClass(), programUniforms, "perFrame");
		if (!(perFrameObj instanceof List<?> perFrame)) return;
		for (Object uniform : perFrame) {
			if (uniform == null || !uniform.getClass().getName().endsWith(".MatrixUniform")) continue;
			Object supplier = getFieldValue(uniform.getClass(), uniform, "value");
			if (supplier != null && supplier.getClass().getName().endsWith("MatrixUniforms$Previous")) {
				seenPrevious.add(supplier);
			}
		}
	}

	private static final class IsolationScope implements AutoCloseable {
		private final Object pipeline;

		private boolean hasFrameCounter;
		private int savedFrameCount;
		private boolean hasTimer;
		private float savedFrameTimeCounter;
		private float savedLastFrameTime;
		private OptionalLong savedLastStartTime;

		private boolean hasCapturedState;
		private Matrix4f savedModelView;
		private Matrix4f savedProjection;
		private Vector3d savedFogColor;
		private float savedFogDensity;
		private float savedDarkness;
		private float savedTickDelta;
		private float savedRealTickDelta;
		private float savedCloudTime;

		private boolean hasCamPosTracker;
		private Vector3d savedShift;
		private Vector3d savedPrevPos;
		private Vector3d savedCurrPos;
		private Vector3d savedPrevUnshifted;
		private Vector3d savedCurrUnshifted;

		private final List<Matrix4f> savedPreviousMatrices = new ArrayList<>();
		private final List<SavedSmoothedFloat> savedSmoothedFloats = new ArrayList<>();
		private final List<SavedTexCopy> savedTextures = new ArrayList<>();
		private final List<SavedSsboCopy> savedSsbos = new ArrayList<>();

		private boolean hasCenterDepthSampleFlag;
		private Object centerDepthSamplerObj;
		private Field centerDepthHasFirstSampleField;
		private boolean savedHasFirstSample;

		private record SavedTexCopy(int liveTexId, BackupTexture backup, int w, int h) {
		}

		private record SavedSsboCopy(int liveBufId, BackupSsbo backup, long size) {
		}

		private record SavedSmoothedFloat(Object target, float accumulator, boolean hasInitial) {
		}

		IsolationScope(Object pipeline) {
			this.pipeline = pipeline;
			saveTimers();
			saveCapturedState();
			saveCameraPositionTracker();
			saveSmoothedFloats();
			savePreviousMatrices();
			savePersistentGpuResources();
		}

		private void saveTimers() {
			try {
				if (frameCounterInstance != null && frameCounterCountField != null) {
					this.savedFrameCount = frameCounterCountField.getInt(frameCounterInstance);
					// Advance frame count cleanly by +1 so ProgramUniforms updates CCTV frame uniforms without huge bit-mask overflow
					frameCounterCountField.setInt(frameCounterInstance, this.savedFrameCount + 1);
					this.hasFrameCounter = true;
				}
			} catch (Throwable ignored) {
			}
			try {
				if (timerInstance != null && timerFrameTimeCounterField != null && timerLastFrameTimeField != null && timerLastStartTimeField != null) {
					this.savedFrameTimeCounter = timerFrameTimeCounterField.getFloat(timerInstance);
					this.savedLastFrameTime = timerLastFrameTimeField.getFloat(timerInstance);
					Object startObj = timerLastStartTimeField.get(timerInstance);
					this.savedLastStartTime = startObj instanceof OptionalLong ol ? ol : OptionalLong.empty();
					this.hasTimer = true;
				}
			} catch (Throwable ignored) {
			}
		}

		private void saveCapturedState() {
			try {
				if (capturedStateInstance == null) return;
				Object mv = csGbufferModelViewField != null ? csGbufferModelViewField.get(capturedStateInstance) : null;
				Object proj = csGbufferProjectionField != null ? csGbufferProjectionField.get(capturedStateInstance) : null;
				Object fog = csFogColorField != null ? csFogColorField.get(capturedStateInstance) : null;
				this.savedModelView = mv instanceof Matrix4fc m ? new Matrix4f(m) : null;
				this.savedProjection = proj instanceof Matrix4fc m ? new Matrix4f(m) : null;
				this.savedFogColor = fog instanceof Vector3d v ? new Vector3d(v) : null;
				this.savedFogDensity = csFogDensityField != null ? csFogDensityField.getFloat(capturedStateInstance) : 0.0f;
				this.savedDarkness = csDarknessField != null ? csDarknessField.getFloat(capturedStateInstance) : 0.0f;
				this.savedTickDelta = csTickDeltaField != null ? csTickDeltaField.getFloat(capturedStateInstance) : 0.0f;
				this.savedRealTickDelta = csRealTickDeltaField != null ? csRealTickDeltaField.getFloat(capturedStateInstance) : 0.0f;
				this.savedCloudTime = csCloudTimeField != null ? csCloudTimeField.getFloat(capturedStateInstance) : 0.0f;
				this.hasCapturedState = true;
			} catch (Throwable ignored) {
			}
		}

		private void saveCameraPositionTracker() {
			try {
				if (cachedCameraPosTracker == null) return;
				this.savedShift = copyVec3d(cptShiftField, cachedCameraPosTracker);
				this.savedPrevPos = copyVec3d(cptPrevPosField, cachedCameraPosTracker);
				this.savedCurrPos = copyVec3d(cptCurrPosField, cachedCameraPosTracker);
				this.savedPrevUnshifted = copyVec3d(cptPrevUnshiftedField, cachedCameraPosTracker);
				this.savedCurrUnshifted = copyVec3d(cptCurrUnshiftedField, cachedCameraPosTracker);
				this.hasCamPosTracker = true;
			} catch (Throwable ignored) {
			}
		}

		private void saveSmoothedFloats() {
			if (smoothedAccField == null || smoothedInitField == null || cachedSmoothedFloats.isEmpty()) return;
			try {
				for (Object sf : cachedSmoothedFloats) {
					savedSmoothedFloats.add(new SavedSmoothedFloat(
							sf, smoothedAccField.getFloat(sf), smoothedInitField.getBoolean(sf)
					));
				}
			} catch (Throwable ignored) {
				savedSmoothedFloats.clear();
			}
		}

		private void savePreviousMatrices() {
			if (prevTrackerMatrixField == null || cachedPreviousTrackers.isEmpty()) return;
			try {
				for (Object tracker : cachedPreviousTrackers) {
					Object mat = prevTrackerMatrixField.get(tracker);
					savedPreviousMatrices.add(mat instanceof Matrix4fc m ? new Matrix4f(m) : null);
				}
			} catch (Throwable ignored) {
				savedPreviousMatrices.clear();
			}
		}

		private void savePersistentGpuResources() {
			try {
				if (!GL.getCapabilities().OpenGL43) {
					return;
				}
				GL42C.glMemoryBarrier(GL42C.GL_ALL_BARRIER_BITS);

				Object renderTargets = getFieldValue(pipeline.getClass(), pipeline, "renderTargets");
				if (renderTargets != null) {
					Object targetsArrObj = getFieldValue(renderTargets.getClass(), renderTargets, "targets");
					Object settingsMapObj = getFieldValue(renderTargets.getClass(), renderTargets, "targetSettingsMap");
					if (targetsArrObj instanceof Object[] targets && settingsMapObj instanceof Map<?, ?> settingsMap) {
						Field mainTexField = null;
						Field altTexField = null;
						Method shouldClearMethod = null;
						for (int i = 0; i < targets.length; i++) {
							Object rt = targets[i];
							if (rt == null) continue;
							Object settings = settingsMap.get(i);
							if (settings == null) continue;
							if (shouldClearMethod == null) {
								shouldClearMethod = settings.getClass().getMethod("shouldClear");
							}
							if (Boolean.TRUE.equals(shouldClearMethod.invoke(settings))) {
								continue;
							}
							if (mainTexField == null) {
								mainTexField = findField(rt.getClass(), "mainTexture");
								altTexField = findField(rt.getClass(), "altTexture");
							}
							if (mainTexField != null) backupGlTexture(mainTexField.getInt(rt));
							if (altTexField != null) backupGlTexture(altTexField.getInt(rt));
						}
					}
				}

				Object customImagesObj = getFieldValue(pipeline.getClass(), pipeline, "customImages");
				if (customImagesObj instanceof Set<?> images && !images.isEmpty()) {
					Method imgShouldClear = null;
					Method imgGetTarget = null;
					Method imgGetId = null;
					Method targetGetGlType = null;
					for (Object glImg : images) {
						if (glImg == null) continue;
						if (imgGetId == null) {
							imgShouldClear = glImg.getClass().getMethod("shouldClear");
							imgGetTarget = glImg.getClass().getMethod("getTarget");
							imgGetId = glImg.getClass().getMethod("getId");
						}
						if (Boolean.TRUE.equals(imgShouldClear.invoke(glImg))) {
							continue;
						}
						Object texType = imgGetTarget.invoke(glImg);
						if (texType != null && targetGetGlType == null) {
							targetGetGlType = texType.getClass().getMethod("getGlType");
						}
						int glTarget = texType != null && targetGetGlType != null
								? ((Integer) targetGetGlType.invoke(texType)) : GL11C.GL_TEXTURE_2D;
						if (glTarget == GL11C.GL_TEXTURE_2D) {
							backupGlTexture((Integer) imgGetId.invoke(glImg));
						}
					}
				}

				Object cds = getFieldValue(pipeline.getClass(), pipeline, "centerDepthSampler");
				if (cds != null) {
					this.centerDepthSamplerObj = cds;
					this.centerDepthHasFirstSampleField = findField(cds.getClass(), "hasFirstSample");
					if (this.centerDepthHasFirstSampleField != null) {
						this.savedHasFirstSample = this.centerDepthHasFirstSampleField.getBoolean(cds);
						this.hasCenterDepthSampleFlag = true;
					}
					Field texField = findField(cds.getClass(), "texture");
					Field altField = findField(cds.getClass(), "altTexture");
					if (texField != null) backupGlTexture(texField.getInt(cds));
					if (altField != null) backupGlTexture(altField.getInt(cds));
				}

				Object ssboHolder = getFieldValue(pipeline.getClass(), pipeline, "shaderStorageBufferHolder");
				if (ssboHolder != null) {
					Object buffersObj = getFieldValue(ssboHolder.getClass(), ssboHolder, "buffers");
					if (buffersObj instanceof Object[] buffers) {
						Method ssboGetId = null;
						Method ssboGetSize = null;
						for (Object buf : buffers) {
							if (buf == null) continue;
							if (ssboGetId == null) {
								ssboGetId = buf.getClass().getMethod("getId");
								ssboGetSize = buf.getClass().getMethod("getSize");
							}
							int id = (Integer) ssboGetId.invoke(buf);
							long sz = (Long) ssboGetSize.invoke(buf);
							if (id > 0 && sz > 0 && sz <= MAX_SSBO_BACKUP_BYTES) {
								backupGlSsbo(id, sz);
							}
						}
					}
				}
			} catch (Throwable ignored) {
			}
		}

		private void backupGlTexture(int srcTex) {
			if (srcTex <= 0 || !GL11C.glIsTexture(srcTex)) {
				return;
			}
			int prevBinding = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
			try {
				GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, srcTex);
				int w = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_WIDTH);
				int h = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_HEIGHT);
				int internalFmt = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_INTERNAL_FORMAT);
				if (w <= 0 || h <= 0 || internalFmt == 0) {
					return;
				}
				int storageFmt = internalFmt == GL11C.GL_RGBA ? GL11C.GL_RGBA8 : internalFmt;
				BackupTexture bt = BACKUP_TEXTURES.computeIfAbsent(srcTex, k -> new BackupTexture());
				if (bt.texId == 0 || bt.width != w || bt.height != h || bt.internalFormat != storageFmt) {
					if (bt.texId > 0) {
						GL11C.glDeleteTextures(bt.texId);
					}
					bt.texId = GL11C.glGenTextures();
					bt.width = w;
					bt.height = h;
					bt.internalFormat = storageFmt;
					GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, bt.texId);
					GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
					GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
					GL42C.glTexStorage2D(GL11C.GL_TEXTURE_2D, 1, storageFmt, w, h);
				}
				GL43C.glCopyImageSubData(
						srcTex, GL11C.GL_TEXTURE_2D, 0, 0, 0, 0,
						bt.texId, GL11C.GL_TEXTURE_2D, 0, 0, 0, 0,
						w, h, 1
				);
				savedTextures.add(new SavedTexCopy(srcTex, bt, w, h));
			} finally {
				GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, prevBinding);
			}
		}

		private void backupGlSsbo(int srcBuf, long size) {
			if (srcBuf <= 0 || !GL15C.glIsBuffer(srcBuf)) {
				return;
			}
			int prevRead = GL11C.glGetInteger(GL31C.GL_COPY_READ_BUFFER);
			int prevWrite = GL11C.glGetInteger(GL31C.GL_COPY_WRITE_BUFFER);
			try {
				BackupSsbo bs = BACKUP_SSBOS.computeIfAbsent(srcBuf, k -> new BackupSsbo());
				if (bs.bufId == 0 || bs.size != size) {
					if (bs.bufId > 0) {
						GL15C.glDeleteBuffers(bs.bufId);
					}
					bs.bufId = GL15C.glGenBuffers();
					bs.size = size;
					GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, bs.bufId);
					GL15C.glBufferData(GL31C.GL_COPY_WRITE_BUFFER, size, GL15C.GL_DYNAMIC_COPY);
				}
				GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, srcBuf);
				GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, bs.bufId);
				GL31C.glCopyBufferSubData(GL31C.GL_COPY_READ_BUFFER, GL31C.GL_COPY_WRITE_BUFFER, 0L, 0L, size);
				savedSsbos.add(new SavedSsboCopy(srcBuf, bs, size));
			} finally {
				GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, prevRead);
				GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, prevWrite);
			}
		}

		@Override
		public void close() {
			try {
				if (GL.getCapabilities().OpenGL43) {
					GL42C.glMemoryBarrier(GL42C.GL_ALL_BARRIER_BITS);
				}
			} catch (Throwable ignored) {
			}

			// Restore persistent colortex / customImages / center-depth textures
			for (SavedTexCopy copy : savedTextures) {
				try {
					if (copy.backup.texId > 0 && GL11C.glIsTexture(copy.liveTexId)) {
						GL43C.glCopyImageSubData(
								copy.backup.texId, GL11C.GL_TEXTURE_2D, 0, 0, 0, 0,
								copy.liveTexId, GL11C.GL_TEXTURE_2D, 0, 0, 0, 0,
								copy.w, copy.h, 1
						);
					}
				} catch (Throwable ignored) {
				}
			}

			// Restore persistent SSBO buffers
			if (!savedSsbos.isEmpty()) {
				int prevRead = GL11C.glGetInteger(GL31C.GL_COPY_READ_BUFFER);
				int prevWrite = GL11C.glGetInteger(GL31C.GL_COPY_WRITE_BUFFER);
				try {
					for (SavedSsboCopy copy : savedSsbos) {
						if (copy.backup.bufId > 0 && GL15C.glIsBuffer(copy.liveBufId)) {
							GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, copy.backup.bufId);
							GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, copy.liveBufId);
							GL31C.glCopyBufferSubData(GL31C.GL_COPY_READ_BUFFER, GL31C.GL_COPY_WRITE_BUFFER, 0L, 0L, copy.size);
						}
					}
				} catch (Throwable ignored) {
				} finally {
					GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, prevRead);
					GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, prevWrite);
				}
			}

			try {
				if (GL.getCapabilities().OpenGL43) {
					GL42C.glMemoryBarrier(GL42C.GL_ALL_BARRIER_BITS);
				}
			} catch (Throwable ignored) {
			}

			if (hasCenterDepthSampleFlag && centerDepthSamplerObj != null && centerDepthHasFirstSampleField != null) {
				try {
					centerDepthHasFirstSampleField.setBoolean(centerDepthSamplerObj, savedHasFirstSample);
				} catch (Throwable ignored) {
				}
			}

			for (SavedSmoothedFloat sf : savedSmoothedFloats) {
				try {
					smoothedAccField.setFloat(sf.target, sf.accumulator);
					smoothedInitField.setBoolean(sf.target, sf.hasInitial);
				} catch (Throwable ignored) {
				}
			}

			// Restore previous-frame matrix trackers
			if (prevTrackerMatrixField != null && savedPreviousMatrices.size() == cachedPreviousTrackers.size()) {
				for (int i = 0; i < cachedPreviousTrackers.size(); i++) {
					Matrix4f saved = savedPreviousMatrices.get(i);
					if (saved == null) continue;
					try {
						Object cur = prevTrackerMatrixField.get(cachedPreviousTrackers.get(i));
						if (cur instanceof Matrix4f curMat) {
							curMat.set(saved);
						} else {
							prevTrackerMatrixField.set(cachedPreviousTrackers.get(i), new Matrix4f(saved));
						}
					} catch (Throwable ignored) {
					}
				}
			}

			// Restore CameraPositionTracker vectors
			if (hasCamPosTracker && cachedCameraPosTracker != null) {
				try {
					restoreVec3d(cptShiftField, cachedCameraPosTracker, savedShift);
					restoreVec3d(cptPrevPosField, cachedCameraPosTracker, savedPrevPos);
					restoreVec3d(cptCurrPosField, cachedCameraPosTracker, savedCurrPos);
					restoreVec3d(cptPrevUnshiftedField, cachedCameraPosTracker, savedPrevUnshifted);
					restoreVec3d(cptCurrUnshiftedField, cachedCameraPosTracker, savedCurrUnshifted);
				} catch (Throwable ignored) {
				}
			}

			// Restore CapturedRenderingState
			if (hasCapturedState && capturedStateInstance != null) {
				try {
					if (csGbufferModelViewField != null && savedModelView != null) {
						csGbufferModelViewField.set(capturedStateInstance, new Matrix4f(savedModelView));
					}
					if (csGbufferProjectionField != null && savedProjection != null) {
						csGbufferProjectionField.set(capturedStateInstance, new Matrix4f(savedProjection));
					}
					restoreVec3d(csFogColorField, capturedStateInstance, savedFogColor);
					if (csFogDensityField != null) csFogDensityField.setFloat(capturedStateInstance, savedFogDensity);
					if (csDarknessField != null) csDarknessField.setFloat(capturedStateInstance, savedDarkness);
					if (csTickDeltaField != null) csTickDeltaField.setFloat(capturedStateInstance, savedTickDelta);
					if (csRealTickDeltaField != null) csRealTickDeltaField.setFloat(capturedStateInstance, savedRealTickDelta);
					if (csCloudTimeField != null) csCloudTimeField.setFloat(capturedStateInstance, savedCloudTime);
				} catch (Throwable ignored) {
				}
			}

			// Restore SystemTimeUniforms.TIMER & COUNTER
			if (hasTimer && timerInstance != null) {
				try {
					timerFrameTimeCounterField.setFloat(timerInstance, savedFrameTimeCounter);
					timerLastFrameTimeField.setFloat(timerInstance, savedLastFrameTime);
					timerLastStartTimeField.set(timerInstance, savedLastStartTime);
				} catch (Throwable ignored) {
				}
			}
			if (hasFrameCounter && frameCounterInstance != null && frameCounterCountField != null) {
				try {
					frameCounterCountField.setInt(frameCounterInstance, savedFrameCount);
				} catch (Throwable ignored) {
				}
			}
		}
	}

	private static Vector3d copyVec3d(Field field, Object target) throws IllegalAccessException {
		if (field == null) return null;
		Object v = field.get(target);
		return v instanceof Vector3d vec ? new Vector3d(vec) : null;
	}

	private static void restoreVec3d(Field field, Object target, Vector3d saved) throws IllegalAccessException {
		if (field == null || saved == null) return;
		Object v = field.get(target);
		if (v instanceof Vector3d vec) {
			vec.set(saved);
		}
	}

	private static Field findField(Class<?> clazz, String name) {
		for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
			try {
				Field f = c.getDeclaredField(name);
				f.setAccessible(true);
				return f;
			} catch (NoSuchFieldException ignored) {
			}
		}
		return null;
	}

	private static Object getFieldValue(Class<?> clazz, Object target, String name) {
		Field f = findField(clazz, name);
		if (f == null) return null;
		try {
			return f.get(target);
		} catch (Throwable ignored) {
			return null;
		}
	}
}
