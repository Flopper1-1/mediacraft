package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.HardDriveTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.item.AudioUpgradeModuleItem;
import com.flopper.mediacraft.item.HardDriveModuleItem;
import com.flopper.mediacraft.item.InternetUpgradeModuleItem;
import com.flopper.mediacraft.item.VideoUpgradeModuleItem;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Interactive Module Picker modal listing every matching upgrade module in the player's inventory,
 * showing the installed local module and optional Auto / Prefer Server / Local Only source mode.
 */
public class ModulePickerScreen extends Screen implements LiveRefreshableScreen {
	public enum ModuleKind {
		VIDEO("Video Module"),
		AUDIO("Audio Module"),
		INTERNET("Internet Module"),
		HARD_DRIVE("Hard Drive Module");

		private final String title;

		ModuleKind(String title) {
			this.title = title;
		}
	}

	private record InvChoice(int slot, ItemStack stack, String label, boolean compatible) {
	}

	private final Screen parent;
	private final String deviceTitle;
	private final ModuleKind kind;
	private final Supplier<ItemStack> currentStackSupplier;
	private final Supplier<String> effectiveSummarySupplier;
	private final @Nullable Supplier<InternetQualityTier> requiredMatchTierSupplier;
	private final @Nullable IntSupplier sourceModeSupplier;
	private final @Nullable IntConsumer sourceModeSetter;
	private final IntConsumer selectSlotCallback;

	private int page = 0;
	private String statusMessage = "";
	private boolean statusError = false;
	private int lastInvSignature = 0;
	private long lastSnapshotVersion = -1L;

	public ModulePickerScreen(
			Screen parent,
			String deviceTitle,
			ModuleKind kind,
			Supplier<ItemStack> currentStackSupplier,
			Supplier<String> effectiveSummarySupplier,
			@Nullable Supplier<InternetQualityTier> requiredMatchTierSupplier,
			@Nullable IntSupplier sourceModeSupplier,
			@Nullable IntConsumer sourceModeSetter,
			IntConsumer selectSlotCallback
	) {
		super(Component.literal("Module Picker"));
		this.parent = parent;
		this.deviceTitle = deviceTitle;
		this.kind = kind;
		this.currentStackSupplier = currentStackSupplier;
		this.effectiveSummarySupplier = effectiveSummarySupplier;
		this.requiredMatchTierSupplier = requiredMatchTierSupplier;
		this.sourceModeSupplier = sourceModeSupplier;
		this.sourceModeSetter = sourceModeSetter;
		this.selectSlotCallback = selectSlotCallback;
	}

	private int computeInventorySignature() {
		if (minecraft == null || minecraft.player == null) return 0;
		Inventory inv = minecraft.player.getInventory();
		int h = 17;
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack s = inv.getItem(i);
			if (matchesKind(s)) {
				h = 31 * h + i;
				h = 31 * h + s.getItem().hashCode();
			}
		}
		ItemStack cur = currentStackSupplier.get();
		h = 31 * h + (cur != null ? cur.getItem().hashCode() : 0);
		return h;
	}

	private boolean matchesKind(ItemStack stack) {
		if (stack == null || stack.isEmpty()) return false;
		return switch (kind) {
			case VIDEO -> stack.getItem() instanceof VideoUpgradeModuleItem;
			case AUDIO -> stack.getItem() instanceof AudioUpgradeModuleItem;
			case INTERNET -> stack.getItem() instanceof InternetUpgradeModuleItem;
			case HARD_DRIVE -> stack.getItem() instanceof HardDriveModuleItem;
		};
	}

	private List<InvChoice> collectChoices() {
		List<InvChoice> list = new ArrayList<>();
		if (minecraft == null || minecraft.player == null) return list;
		InternetQualityTier reqTier = requiredMatchTierSupplier != null ? requiredMatchTierSupplier.get() : null;
		Inventory inv = minecraft.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack s = inv.getItem(i);
			if (!matchesKind(s)) continue;
			boolean ok = true;
			String spec = "";
			if (s.getItem() instanceof VideoUpgradeModuleItem vm) {
				VideoQualityTier vt = vm.getTier();
				spec = vt.getDisplayName() + " (" + vt.formatSpec() + ")";
				if (reqTier != null && !reqTier.matchesVideoTier(vt)) ok = false;
			} else if (s.getItem() instanceof AudioUpgradeModuleItem am) {
				AudioQualityTier at = am.getTier();
				spec = at.getDisplayName() + " (" + at.formatSpec() + ")";
				if (reqTier != null && !reqTier.matchesAudioTier(at)) ok = false;
			} else if (s.getItem() instanceof InternetUpgradeModuleItem im) {
				InternetQualityTier it = im.getTier();
				spec = it.getDisplayName() + " (" + it.formatSpec() + ")";
			} else if (s.getItem() instanceof HardDriveModuleItem hdm) {
				HardDriveTier hdt = hdm.getTier();
				spec = hdt.getDisplayName() + " (" + hdt.formatSpec() + ")";
			}
			String label = "[Slot " + i + "] " + spec + (ok ? "" : " [Tier Mismatch]");
			list.add(new InvChoice(i, s, label, ok));
		}
		return list;
	}

	@Override
	protected void init() {
		clearWidgets();
		this.lastInvSignature = computeInventorySignature();
		this.lastSnapshotVersion = ClientNetworkDirectory.getSnapshotVersion();

		int cx = this.width / 2;
		int top = Math.max(8, this.height / 2 - 128);

		ItemStack cur = currentStackSupplier.get();
		boolean hasCur = cur != null && !cur.isEmpty();

		if (sourceModeSupplier != null && sourceModeSetter != null) {
			this.addRenderableWidget(Button.builder(
					Component.literal(hasCur ? "Eject Current" : "Slot Empty"),
					b -> {
						if (!hasCur) {
							statusMessage = "Slot is already empty.";
							statusError = false;
							return;
						}
						selectSlotCallback.accept(-1);
						statusMessage = "Ejecting " + kind.title + "...";
						statusError = false;
					}
			).bounds(cx - 190, top + 46, 186, 18).build());

			int mode = sourceModeSupplier.getAsInt();
			this.addRenderableWidget(Button.builder(
					Component.literal(ServerLinkUiHelper.formatModuleSource(mode)),
					b -> {
						int next = ServerLinkUiHelper.nextModuleSource(sourceModeSupplier.getAsInt());
						sourceModeSetter.accept(next);
						b.setMessage(Component.literal(ServerLinkUiHelper.formatModuleSource(next)));
						statusMessage = "Module source updated.";
						statusError = false;
					}
			).bounds(cx + 4, top + 46, 186, 18).build());
		} else {
			this.addRenderableWidget(Button.builder(
					Component.literal(hasCur ? "Eject Current Module" : "Slot Empty"),
					b -> {
						if (!hasCur) {
							statusMessage = "Slot is already empty.";
							statusError = false;
							return;
						}
						selectSlotCallback.accept(-1);
						statusMessage = "Ejecting " + kind.title + "...";
						statusError = false;
					}
			).bounds(cx - 190, top + 46, 380, 18).build());
		}

		List<InvChoice> choices = collectChoices();
		int perPage = 5;
		int maxPage = Math.max(0, (choices.size() - 1) / perPage);
		page = Math.max(0, Math.min(maxPage, page));

		for (int row = 0; row < perPage; row++) {
			int idx = page * perPage + row;
			if (idx >= choices.size()) break;
			InvChoice ch = choices.get(idx);
			int ry = top + 74 + row * 21;
			this.addRenderableWidget(Button.builder(Component.literal(ch.label()), b -> {
				if (!ch.compatible()) {
					InternetQualityTier req = requiredMatchTierSupplier != null ? requiredMatchTierSupplier.get() : null;
					statusMessage = "Requires " + (req != null ? req.getDisplayName() : "matching") + " tier!";
					statusError = true;
					return;
				}
				selectSlotCallback.accept(ch.slot());
				statusMessage = "Selected slot " + ch.slot() + "!";
				statusError = false;
			}).bounds(cx - 190, ry, 380, 19).build());
		}

		this.addRenderableWidget(Button.builder(Component.literal("< Prev"), b -> {
			page = Math.max(0, page - 1);
			init();
		}).bounds(cx - 190, top + 186, 80, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Back"), b -> returnToParent())
				.bounds(cx - 50, top + 186, 100, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Next >"), b -> {
			page = Math.min(maxPage, page + 1);
			init();
		}).bounds(cx + 110, top + 186, 80, 18).build());
	}

	private void returnToParent() {
		if (minecraft != null) {
			minecraft.gui.setScreen(parent);
			if (parent instanceof LiveRefreshableScreen refreshable) {
				refreshable.onLiveNetworkUpdate(null, null);
			}
		}
	}

	@Override
	public void tick() {
		super.tick();
		if (computeInventorySignature() != lastInvSignature
				|| ClientNetworkDirectory.getSnapshotVersion() != lastSnapshotVersion) {
			init();
		}
	}

	@Override
	public void onLiveNetworkUpdate(@Nullable Boolean actionOk, @Nullable String feedbackMessage) {
		if (feedbackMessage != null && !feedbackMessage.isBlank()) {
			this.statusMessage = feedbackMessage;
			this.statusError = Boolean.FALSE.equals(actionOk);
		}
		init();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		int cx = this.width / 2;
		int top = Math.max(8, this.height / 2 - 128);
		gui.fill(cx - 202, top - 8, cx + 202, top + 226, 0xEE12151C);
		super.extractRenderState(gui, mouseX, mouseY, partialTick);

		gui.centeredText(this.font, "Module Picker - " + deviceTitle + " (" + kind.title + ")", cx, top + 2, 0xFFFFFFFF);
		ItemStack cur = currentStackSupplier.get();
		String installedStr = "Local Slot: " + ((cur != null && !cur.isEmpty()) ? cur.getHoverName().getString() : "Empty");
		gui.centeredText(this.font, installedStr, cx, top + 16, 0xFFFFDD66);
		String eff = effectiveSummarySupplier.get();
		gui.centeredText(this.font, eff, cx, top + 29, 0xFF66EEFF);

		if (collectChoices().isEmpty()) {
			gui.centeredText(this.font, "No " + kind.title + "s found in your inventory.", cx, top + 112, 0xFFAAAAAA);
		}
		if (!statusMessage.isEmpty()) {
			gui.centeredText(this.font, statusMessage, cx, top + 210, statusError ? 0xFFFF6666 : 0xFFAAFFAA);
		}
	}

	@Override
	public void onClose() {
		returnToParent();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
