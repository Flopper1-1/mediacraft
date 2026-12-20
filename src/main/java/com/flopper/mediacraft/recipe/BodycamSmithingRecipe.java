package com.flopper.mediacraft.recipe;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.core.BodycamHelper;
import com.flopper.mediacraft.core.ModDataComponents;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.PlacementInfo;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SmithingRecipe;
import net.minecraft.world.item.crafting.SmithingRecipeInput;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Optional;

/**
 * Smithing Table recipe installing a Bodycam onto a Helmet or Chestplate without requiring any mineral addition:
 * Template = Bodycam, Base = Helmet or Chestplate (#minecraft:trimmable_armor), Addition = Empty.
 */
public class BodycamSmithingRecipe implements SmithingRecipe {
	public static final MapCodec<BodycamSmithingRecipe> MAP_CODEC = RecordCodecBuilder.mapCodec(inst -> inst.group(
			Ingredient.CODEC.fieldOf("template").forGetter(r -> r.template),
			Ingredient.CODEC.fieldOf("base").forGetter(r -> r.base)
	).apply(inst, BodycamSmithingRecipe::new));

	public static final StreamCodec<RegistryFriendlyByteBuf, BodycamSmithingRecipe> STREAM_CODEC = StreamCodec.composite(
			Ingredient.CONTENTS_STREAM_CODEC, r -> r.template,
			Ingredient.CONTENTS_STREAM_CODEC, r -> r.base,
			BodycamSmithingRecipe::new
	);

	public static final RecipeSerializer<BodycamSmithingRecipe> SERIALIZER = Registry.register(
			BuiltInRegistries.RECIPE_SERIALIZER,
			MediaCraftMod.id("bodycam_smithing"),
			new RecipeSerializer<>() {
				@Override
				public MapCodec<BodycamSmithingRecipe> codec() {
					return MAP_CODEC;
				}

				@Override
				public StreamCodec<RegistryFriendlyByteBuf, BodycamSmithingRecipe> streamCodec() {
					return STREAM_CODEC;
				}
			}
	);

	private final Ingredient template;
	private final Ingredient base;

	public BodycamSmithingRecipe(Ingredient template, Ingredient base) {
		this.template = template;
		this.base = base;
	}

	@Override
	public boolean matches(SmithingRecipeInput input, Level level) {
		if (!input.addition().isEmpty()) {
			return false;
		}
		if (Boolean.TRUE.equals(input.base().get(ModDataComponents.BODYCAM_ATTACHED))) {
			return false;
		}
		if (!BodycamHelper.isValidBodycamArmor(input.base())) {
			return false;
		}
		return this.template.test(input.template()) && this.base.test(input.base());
	}

	@Override
	public ItemStack assemble(SmithingRecipeInput input, HolderLookup.Provider registries) {
		ItemStack result = input.base().copyWithCount(1);
		result.set(ModDataComponents.BODYCAM_ATTACHED, true);
		return result;
	}

	@Override
	public Optional<Ingredient> templateIngredient() {
		return Optional.of(this.template);
	}

	@Override
	public Ingredient baseIngredient() {
		return this.base;
	}

	@Override
	public Optional<Ingredient> additionIngredient() {
		return Optional.empty();
	}

	@Override
	public RecipeSerializer<? extends SmithingRecipe> getSerializer() {
		return SERIALIZER;
	}

	@Override
	public PlacementInfo placementInfo() {
		return PlacementInfo.create(List.of(this.template, this.base));
	}

	@Override
	public boolean isSpecial() {
		return false;
	}

	@Override
	public boolean showNotification() {
		return true;
	}

	@Override
	public String group() {
		return "";
	}

	public static void initialize() {
		// Triggers static registration
	}
}
