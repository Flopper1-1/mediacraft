package com.flopper.mediacraft.client.render;

import com.flopper.mediacraft.MediaCraftMod;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.IronGolemRenderer;
import net.minecraft.client.renderer.entity.state.IronGolemRenderState;
import net.minecraft.resources.Identifier;

/**
 * Renders Gold Golems using a custom golden golem texture.
 */
public class GoldGolemRenderer extends IronGolemRenderer {
    private static final Identifier GOLD_GOLEM_TEXTURE = MediaCraftMod.id("textures/entity/gold_golem.png");

    public GoldGolemRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public Identifier getTextureLocation(IronGolemRenderState state) {
        return GOLD_GOLEM_TEXTURE;
    }
}
