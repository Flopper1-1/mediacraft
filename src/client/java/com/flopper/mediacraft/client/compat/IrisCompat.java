package com.flopper.mediacraft.client.compat;

import net.fabricmc.loader.api.FabricLoader;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Runtime reflection bridge to Iris Shaders so MediaCraft avoids shadow-pass overlay glitches
 * AND isolates offscreen Security Camera 3D captures from Iris's main-frame temporal uniforms,
 * camera tracking, and persistent colortex buffers.
 */
public final class IrisCompat {
	private static final boolean IRIS_LOADED = FabricLoader.getInstance().isModLoaded("iris");
	private static volatile boolean initialized = false;
	private static volatile Object irisApiInstance = null;
	private static volatile Method isShaderPackInUseMethod = null;
	private static volatile Method isRenderingShadowPassMethod = null;

	// Reflection handles for isolated secondary camera captures
	private static volatile boolean isolationReflectInit = false;
	private static volatile boolean isolationReflectReady = false;
	private static volatile Method getPipelineManagerMethod = null;
	private static volatile Method getPipelineNullableMethod = null;
	private static volatile Field pmPipelineField = null;
	private static volatile Class<?> irisRenderingPipelineClass = null;
	private static volatile Object cachedVanillaPipeline = null;
	private static volatile boolean vanillaPipelineAttempted = false;

	private static volatile Object frameCounterInstance = null;
	private static volatile Field frameCounterCountField = null;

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
	private static Object cachedCameraPosTracker = null;
	private static Field cptShiftField = null;
	private static Field cptPrevPosField = null;
	private static Field cptCurrPosField = null;
	private static Field cptPrevUnshiftedField = null;
	private static Field cptCurrUnshiftedField = null;

	// Persistent (clear == false) render target backup textures keyed by Iris GL texture id
	private static final Map<Integer, BackupTexture> BACKUP_TEXTURES = new java.util.HashMap<>();

	private static final class BackupTexture {
		int texId;
		int width;
		int height;
		int internalFormat;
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
			pmPipelineField = findField(pmClass, "pipeline");
			irisRenderingPipelineClass = Class.forName("net.irisshaders.iris.pipeline.IrisRenderingPipeline");

			Class<?> sysTimeClass = Class.forName("net.irisshaders.iris.uniforms.SystemTimeUniforms");
			frameCounterInstance = getFieldValue(sysTimeClass, null, "COUNTER");
			if (frameCounterInstance != null) {
				frameCounterCountField = findField(frameCounterInstance.getClass(), "count");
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
	 * Snapshots Iris's per-frame uniform counter, captured camera/projection matrices,
	 * previous-frame temporal state, camera position tracker, and persistent (clear=false)
	 * shader render targets before an offscreen Security Camera render, restoring everything on close.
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
			Object vanillaPipe = getOrCreateVanillaPipeline();
			if (vanillaPipe != null && pmPipelineField != null) {
				return new PipelineSwapScope(pm, pipeline, vanillaPipe);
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
	 * Deletes cached GL backup textures owned by Iris isolation (call on level unload or pipeline swap).
	 */
	public static void releaseBackupTextures() {
		cachedPipeline = null;
		cachedPreviousTrackers.clear();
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
	}

	private static void rebuildPipelineCache(Object pipeline) {
		releaseBackupTextures();
		cachedPipeline = pipeline;

		// 1. Discover CameraUniforms$CameraPositionTracker via updateNotifier.listeners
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
							if (candidate != null && candidate.getClass().getName().endsWith("CameraUniforms$CameraPositionTracker")) {
								cachedCameraPosTracker = candidate;
								Class<?> cptClass = candidate.getClass();
								cptShiftField = findField(cptClass, "shift");
								cptPrevPosField = findField(cptClass, "previousCameraPosition");
								cptCurrPosField = findField(cptClass, "currentCameraPosition");
								cptPrevUnshiftedField = findField(cptClass, "previousCameraPositionUnshifted");
								cptCurrUnshiftedField = findField(cptClass, "currentCameraPositionUnshifted");
								break;
							}
						}
						if (cachedCameraPosTracker != null) break;
					}
				}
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

	private static Object getOrCreateVanillaPipeline() {
		if (cachedVanillaPipeline != null || vanillaPipelineAttempted) {
			return cachedVanillaPipeline;
		}
		vanillaPipelineAttempted = true;
		try {
			Class<?> vanillaPipeClass = Class.forName("net.irisshaders.iris.pipeline.VanillaRenderingPipeline");
			var ctor = vanillaPipeClass.getDeclaredConstructor();
			ctor.setAccessible(true);
			cachedVanillaPipeline = ctor.newInstance();
		} catch (Throwable ignored) {
			cachedVanillaPipeline = null;
		}
		return cachedVanillaPipeline;
	}

	/**
	 * Swaps Iris's active PipelineManager pipeline to Iris's lightweight VanillaRenderingPipeline
	 * during offscreen CCTV captures so shader shadow passes, TAA, SSBOs, and colortex buffers are
	 * never disturbed (stopping shader spazzing while keeping real 3D live feeds).
	 */
	private static final class PipelineSwapScope implements AutoCloseable {
		private final Object pipelineManager;
		private final Object originalPipeline;
		private boolean hasFrameCounter;
		private int savedFrameCount;
		private boolean hasCapturedState;
		private Matrix4f savedModelView;
		private Matrix4f savedProjection;
		private Vector3d savedFogColor;
		private float savedFogDensity;
		private float savedDarkness;
		private float savedTickDelta;
		private float savedRealTickDelta;
		private float savedCloudTime;

		PipelineSwapScope(Object pipelineManager, Object originalPipeline, Object vanillaPipeline) {
			this.pipelineManager = pipelineManager;
			this.originalPipeline = originalPipeline;
			try {
				if (frameCounterInstance != null && frameCounterCountField != null) {
					this.savedFrameCount = frameCounterCountField.getInt(frameCounterInstance);
					this.hasFrameCounter = true;
				}
			} catch (Throwable ignored) {
			}
			try {
				if (capturedStateInstance != null) {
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
				}
			} catch (Throwable ignored) {
			}
			try {
				pmPipelineField.set(pipelineManager, vanillaPipeline);
			} catch (Throwable ignored) {
			}
		}

		@Override
		public void close() {
			try {
				pmPipelineField.set(pipelineManager, originalPipeline);
			} catch (Throwable ignored) {
			}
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
			if (hasFrameCounter && frameCounterInstance != null && frameCounterCountField != null) {
				try {
					frameCounterCountField.setInt(frameCounterInstance, savedFrameCount);
				} catch (Throwable ignored) {
				}
			}
		}
	}

	private static final class IsolationScope implements AutoCloseable {
		private final Object pipeline;

		private boolean hasFrameCounter;
		private int savedFrameCount;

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
		private final List<SavedTexCopy> savedTextures = new ArrayList<>();

		private boolean hasCenterDepthSampleFlag;
		private Object centerDepthSamplerObj;
		private Field centerDepthHasFirstSampleField;
		private boolean savedHasFirstSample;

		private record SavedTexCopy(int liveTexId, BackupTexture backup, int w, int h) {
		}

		IsolationScope(Object pipeline) {
			this.pipeline = pipeline;
			saveFrameCounter();
			saveCapturedState();
			saveCameraPositionTracker();
			savePreviousMatrices();
			savePersistentRenderTargets();
		}

		private void saveFrameCounter() {
			try {
				if (frameCounterInstance != null && frameCounterCountField != null) {
					this.savedFrameCount = frameCounterCountField.getInt(frameCounterInstance);
					// Force ProgramUniforms.update() to treat the CCTV render as a distinct frame ID
					frameCounterCountField.setInt(frameCounterInstance, this.savedFrameCount ^ 0x40000000);
					this.hasFrameCounter = true;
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

		private void savePersistentRenderTargets() {
			try {
				if (!GL.getCapabilities().OpenGL43) {
					return;
				}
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
							if (mainTexField != null) {
								backupGlTexture(mainTexField.getInt(rt));
							}
							if (altTexField != null) {
								backupGlTexture(altTexField.getInt(rt));
							}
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
					if (texField != null) {
						backupGlTexture(texField.getInt(cds));
					}
					if (altField != null) {
						backupGlTexture(altField.getInt(cds));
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

		@Override
		public void close() {
			// Restore persistent colortex / center-depth textures first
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
			if (hasCenterDepthSampleFlag && centerDepthSamplerObj != null && centerDepthHasFirstSampleField != null) {
				try {
					centerDepthHasFirstSampleField.setBoolean(centerDepthSamplerObj, savedHasFirstSample);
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

			// Restore SystemTimeUniforms.COUNTER so the player's main frame advances cleanly from savedFrameCount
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
