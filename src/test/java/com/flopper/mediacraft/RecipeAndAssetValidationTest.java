package com.flopper.mediacraft;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RecipeAndAssetValidationTest {
	private static final List<String> ALL_ITEMS = List.of(
			"portable_music_player", "custom_music_disc", "photo_camera", "photo_paper",
			"printed_photo", "video_camera", "flash_drive", "bodycam", "headphones",
			"security_camera", "camera_360", "monitor", "server", "wireless_access_point", "wire",
			"hard_drive_copper", "hard_drive_iron", "hard_drive_gold", "hard_drive_diamond", "hard_drive_netherite",
			"audio_module_copper", "audio_module_iron", "audio_module_gold", "audio_module_diamond", "audio_module_netherite",
			"video_module_copper", "video_module_iron", "video_module_gold", "video_module_diamond", "video_module_netherite",
			"internet_module_copper", "internet_module_iron", "internet_module_gold", "internet_module_diamond", "internet_module_netherite"
	);

	private static final List<String> ITEM_TEXTURES = List.of(
			"portable_music_player", "custom_music_disc", "photo_camera", "photo_paper",
			"printed_photo", "video_camera", "flash_drive", "bodycam", "headphones",
			"wire",
			"hard_drive_copper", "hard_drive_iron", "hard_drive_gold", "hard_drive_diamond", "hard_drive_netherite",
			"audio_module_copper", "audio_module_iron", "audio_module_gold", "audio_module_diamond", "audio_module_netherite",
			"video_module_copper", "video_module_iron", "video_module_gold", "video_module_diamond", "video_module_netherite",
			"internet_module_copper", "internet_module_iron", "internet_module_gold", "internet_module_diamond", "internet_module_netherite"
	);

	private static final List<String> BLOCK_TEXTURES = List.of(
			"security_camera", "security_camera_lens", "security_camera_back", "camera_360_body", "camera_360_visor",
			"monitor_front", "monitor_side",
			"server_front", "server_front_off", "server_side", "wap_top", "wap_side", "wire"
	);

	private static final List<String> BLOCKS = List.of("security_camera", "camera_360", "monitor", "server", "wireless_access_point");

	private static final List<String> RECIPES = List.of(
			"portable_music_player", "custom_music_disc", "photo_camera", "photo_paper",
			"video_camera", "flash_drive", "bodycam", "bodycam_armor_trim", "headphones",
			"security_camera", "camera_360", "monitor", "server", "wireless_access_point", "wire",
			"hard_drive_copper", "hard_drive_iron", "hard_drive_gold", "hard_drive_diamond", "hard_drive_netherite",
			"audio_module_copper", "audio_module_iron", "audio_module_gold", "audio_module_diamond", "audio_module_netherite",
			"video_module_copper", "video_module_iron", "video_module_gold", "video_module_diamond", "video_module_netherite",
			"internet_module_copper", "internet_module_iron", "internet_module_gold", "internet_module_diamond", "internet_module_netherite"
	);

	private static final List<String> ADVANCEMENTS = List.of(
			"root", "portable_jams", "mixtape_master", "dj_playlist", "studio_engineer", "total_silence",
			"say_cheese", "lights_camera_action", "bodycam_ready", "cinema_4k",
			"watching_closely", "big_brother", "big_screen", "wireless_network", "global_surveillance",
			"server_admin", "mesh_network", "cross_dim_stream"
	);

	@Test
	void allAssetsRecipesAndTranslationsExistAndAreValidJson() throws Exception {
		Path res = Path.of("src/main/resources");
		assertTrue(Files.isRegularFile(res.resolve("assets/mediacraft/icon.png")));

		JsonObject lang = JsonParser.parseString(
				Files.readString(res.resolve("assets/mediacraft/lang/en_us.json"))
		).getAsJsonObject();

		for (String texName : ITEM_TEXTURES) {
			Path tex = res.resolve("assets/mediacraft/textures/item/" + texName + ".png");
			assertTrue(Files.isRegularFile(tex), "Missing item texture: " + tex);
		}
		for (String texName : BLOCK_TEXTURES) {
			Path tex = res.resolve("assets/mediacraft/textures/block/" + texName + ".png");
			assertTrue(Files.isRegularFile(tex), "Missing block texture: " + tex);
		}

		for (String item : ALL_ITEMS) {
			Path itemDef = res.resolve("assets/mediacraft/items/" + item + ".json");
			Path model = res.resolve("assets/mediacraft/models/item/" + item + ".json");
			assertTrue(Files.isRegularFile(itemDef), "Missing MC 26.3 item def: " + itemDef);
			assertTrue(Files.isRegularFile(model), "Missing item model: " + model);
			JsonParser.parseString(Files.readString(itemDef));
			JsonParser.parseString(Files.readString(model));
			assertTrue(lang.has("item.mediacraft." + item), "Missing translation for " + item);
		}

		for (String blk : BLOCKS) {
			Path bs = res.resolve("assets/mediacraft/blockstates/" + blk + ".json");
			Path bm = res.resolve("assets/mediacraft/models/block/" + blk + ".json");
			assertTrue(Files.isRegularFile(bs), "Missing blockstate: " + bs);
			assertTrue(Files.isRegularFile(bm), "Missing block model: " + bm);
			JsonParser.parseString(Files.readString(bs));
			JsonParser.parseString(Files.readString(bm));
			assertTrue(lang.has("block.mediacraft." + blk), "Missing block translation for " + blk);
		}

		for (String rec : RECIPES) {
			Path recipe = res.resolve("data/mediacraft/recipe/" + rec + ".json");
			assertTrue(Files.isRegularFile(recipe), "Missing recipe: " + recipe);
			JsonObject obj = JsonParser.parseString(Files.readString(recipe)).getAsJsonObject();
			assertTrue(obj.has("type"), "Recipe missing type: " + rec);
		}

		JsonParser.parseString(Files.readString(res.resolve("assets/mediacraft/models/block/security_camera_floor.json")));
		JsonParser.parseString(Files.readString(res.resolve("assets/mediacraft/models/block/security_camera_ceiling.json")));
		JsonParser.parseString(Files.readString(res.resolve("assets/mediacraft/models/block/camera_360_floor.json")));
		JsonParser.parseString(Files.readString(res.resolve("assets/mediacraft/models/block/camera_360_ceiling.json")));
		JsonParser.parseString(Files.readString(res.resolve("assets/mediacraft/models/block/server_off.json")));
		JsonObject soundsJson = JsonParser.parseString(
				Files.readString(res.resolve("assets/mediacraft/sounds.json"))
		).getAsJsonObject();
		assertTrue(soundsJson.has("block.server.fan"), "sounds.json must define block.server.fan");
		assertTrue(Files.isRegularFile(res.resolve("assets/mediacraft/sounds/block/server_fan.ogg")),
				"Missing Ogg Vorbis server_fan.ogg");
		assertEquals("Interdimensional Cable", lang.get("advancement.mediacraft.cross_dim_stream.title").getAsString());
		JsonObject trimRecipe = JsonParser.parseString(
				Files.readString(res.resolve("data/mediacraft/recipe/bodycam_armor_trim.json"))
		).getAsJsonObject();
		assertEquals("mediacraft:bodycam_smithing", trimRecipe.get("type").getAsString());
		assertFalse(trimRecipe.has("addition"), "Bodycam smithing recipe must not require a mineral addition");

		for (String adv : ADVANCEMENTS) {
			Path advPath = res.resolve("data/mediacraft/advancement/" + adv + ".json");
			assertTrue(Files.isRegularFile(advPath), "Missing advancement: " + advPath);
			JsonObject advObj = JsonParser.parseString(Files.readString(advPath)).getAsJsonObject();
			assertTrue(advObj.has("display"), "Advancement missing display: " + adv);
			assertTrue(advObj.has("criteria"), "Advancement missing criteria: " + adv);
			assertTrue(lang.has("advancement.mediacraft." + adv + ".title"), "Missing adv title: " + adv);
			assertTrue(lang.has("advancement.mediacraft." + adv + ".description"), "Missing adv description: " + adv);
		}

		JsonParser.parseString(Files.readString(res.resolve("assets/mediacraft/blockstates/wire.json")));
		JsonParser.parseString(Files.readString(res.resolve("assets/mediacraft/models/block/wire_core.json")));
		JsonParser.parseString(Files.readString(res.resolve("assets/mediacraft/models/block/wire_arm.json")));
		assertTrue(lang.has("block.mediacraft.wire"), "Missing block.mediacraft.wire translation");
		assertFalse(lang.has("entity.mediacraft.gold_golem"), "Gold golem translation must be removed");
		assertFalse(lang.has("item.mediacraft.premises_permit"), "Premises permit translation must be removed");
		assertFalse(lang.has("item.mediacraft.construction_permit"), "Construction permit translation must be removed");
		assertFalse(Files.exists(res.resolve("data/mediacraft/worldgen/structure/advanced_village.json")),
				"Advanced village structure must be removed");
		assertFalse(Files.exists(res.resolve("data/minecraft/worldgen/structure_set/villages.json")),
				"Vanilla villages override must be removed");
		assertFalse(Files.exists(res.resolve("data/minecraft/tags/point_of_interest_type/acquirable_job_site.json")),
				"Villager job site tag override must be removed");

		JsonParser.parseString(Files.readString(res.resolve("fabric.mod.json")));
		JsonParser.parseString(Files.readString(res.resolve("mediacraft.mixins.json")));
		JsonParser.parseString(Files.readString(Path.of("src/client/resources/mediacraft.client.mixins.json")));
		JsonParser.parseString(Files.readString(Path.of("packaging/modrinth.index.json")));
	}
}
