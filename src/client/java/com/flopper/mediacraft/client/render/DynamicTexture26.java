package com.flopper.mediacraft.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

import java.util.function.Supplier;

/**
 * Lightweight dynamic 2D texture wrapper over MC 26.4's TextureResources + ExternalTextureProvider.
 */
public final class DynamicTexture26 implements AutoCloseable {
	private final Identifier id;
	private final NativeImage pixels;
	private final TextureResources resources;
	private boolean closed = false;

	public DynamicTexture26(Identifier id, Supplier<String> label, NativeImage pixels) {
		this.id = id;
		this.pixels = pixels;
		this.resources = TextureResources.from2dImage(label, pixels);
		Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(this.resources));
	}

	public NativeImage getPixels() {
		return this.closed ? null : this.pixels;
	}

	public void upload() {
		if (!this.closed) {
			this.pixels.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), this.resources.texture());
		}
	}

	@Override
	public void close() {
		if (!this.closed) {
			this.closed = true;
			Minecraft.getInstance().getTextureManager().release(this.id);
			this.resources.close();
			this.pixels.close();
		}
	}
}
