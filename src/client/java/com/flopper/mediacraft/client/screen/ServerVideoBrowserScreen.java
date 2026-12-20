package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.client.audio.StreamingOpenAlPlayer;
import com.flopper.mediacraft.client.media.ClientMediaCache;
import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.core.HardDriveTier;
import com.flopper.mediacraft.core.VideoFilter;
import com.flopper.mediacraft.media.McavContainer.DecodedFrame;
import com.flopper.mediacraft.media.McavContainer.McavReader;
import com.flopper.mediacraft.media.MediaStorageManager;
import com.flopper.mediacraft.media.VideoFilterProcessor;
import com.flopper.mediacraft.network.MediaNetworkState.ServerEntry;
import com.flopper.mediacraft.network.MediaNetworkState.ServerVideoEntry;
import com.flopper.mediacraft.network.ModNetworking.ServerLibraryActionC2SPayload;
import com.flopper.mediacraft.network.ModNetworking.UpdateMonitorC2SPayload;
import com.flopper.mediacraft.network.ModNetworking.UpdateServerC2SPayload;
import com.flopper.mediacraft.network.ModNetworking.VideoCameraActionC2SPayload;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Shared Net Video Browser supporting:
 * - Public Mode: everyone can browse/watch/play ONLY videos manually published to public mode
 * - Private Library: protected by the Server Password; owners can always view all stored videos,
 *   and users with access + password can upload, manually Publish/Unpublish, and manage videos
 */
public class ServerVideoBrowserScreen extends Screen implements LiveRefreshableScreen {
    public enum BrowserMode {
        SERVER_OWNER,
        VIDEO_CAMERA,
        MONITOR
    }

    private static final String PREVIEW_AUDIO_KEY = "mediacraft:server_browser_preview";

    private final Screen parent;
    private final BrowserMode mode;
    private final UUID serverId;
    @Nullable
    private final BlockPos blockPos;
    @Nullable
    private final InteractionHand hand;
    @Nullable
    private final UUID deviceId;
    private final boolean hasFlashDrive;

    private boolean publicMode;
    private String serverPassword;
    private EditBox libraryPasswordBox;
    private String savedPasswordInput = "";
    private int page = 0;
    private String statusMessage = "";
    private boolean statusError = false;
    private long lastSnapshotVersion = -1L;

    @Nullable
    private ServerVideoEntry previewingEntry = null;
    @Nullable
    private McavReader reader = null;
    private long playbackPosMs = 0L;
    private long lastTickNanos = System.nanoTime();
    private int currentFrameIdx = -1;
    private boolean playing = false;
    private boolean audioStarted = false;
    @Nullable
    private DynamicTexture frameTexture = null;
    @Nullable
    private Identifier frameTextureId = null;

    private ServerVideoBrowserScreen(
            Screen parent,
            BrowserMode mode,
            UUID serverId,
            @Nullable BlockPos blockPos,
            @Nullable InteractionHand hand,
            @Nullable UUID deviceId,
            boolean hasFlashDrive,
            boolean startPublicMode,
            String serverPassword
    ) {
        super(Component.literal("Server Video Storage"));
        this.parent = parent;
        this.mode = mode;
        this.serverId = serverId;
        this.blockPos = blockPos;
        this.hand = hand;
        this.deviceId = deviceId;
        this.hasFlashDrive = hasFlashDrive;
        this.publicMode = startPublicMode;
        this.serverPassword = serverPassword != null ? serverPassword : "";
        this.savedPasswordInput = this.serverPassword;
    }

    public static ServerVideoBrowserScreen forServer(
            Screen parent, BlockPos serverPos, UUID serverId, boolean startPublicMode, String serverPassword
    ) {
        return new ServerVideoBrowserScreen(
                parent, BrowserMode.SERVER_OWNER, serverId, serverPos, null, null, false, startPublicMode, serverPassword
        );
    }

    public static ServerVideoBrowserScreen forMonitor(
            Screen parent, BlockPos monitorCtrlPos, UUID serverId, UUID monitorDeviceId, boolean hasFlashDrive
    ) {
        return new ServerVideoBrowserScreen(
                parent, BrowserMode.MONITOR, serverId, monitorCtrlPos, null, monitorDeviceId, hasFlashDrive, true, ""
        );
    }

    public static ServerVideoBrowserScreen forVideoCamera(
            Screen parent, InteractionHand hand, UUID serverId, UUID cameraDeviceId, boolean hasFlashDrive
    ) {
        return new ServerVideoBrowserScreen(
                parent, BrowserMode.VIDEO_CAMERA, serverId, null, hand, cameraDeviceId, hasFlashDrive, true, ""
        );
    }

    private boolean isLocalOwner(ServerEntry entry) {
        return entry != null && minecraft != null && minecraft.player != null
                && entry.isOwner(minecraft.player.getUUID());
    }

    private boolean isLibraryUnlocked(ServerEntry entry) {
        if (entry == null) return false;
        return !entry.hasPassword || entry.libraryUnlockedForViewer;
    }

    @Override
    protected void init() {
        if (this.libraryPasswordBox != null) {
            this.savedPasswordInput = this.libraryPasswordBox.getValue();
        }
        clearWidgets();
        this.lastSnapshotVersion = ClientNetworkDirectory.getSnapshotVersion();
        int cx = this.width / 2;
        int top = Math.max(8, this.height / 2 - 128);

        if (previewingEntry != null) {
            this.libraryPasswordBox = null;
            this.addRenderableWidget(Button.builder(Component.literal("< Back to List"), b -> {
                stopPreview();
                init();
            }).bounds(cx - 190, top + 200, 120, 18).build());

            this.addRenderableWidget(Button.builder(
                    Component.literal(playing ? "Pause" : "Play"),
                    b -> {
                        playing = !playing;
                        b.setMessage(Component.literal(playing ? "Pause" : "Play"));
                        if (!playing) {
                            StreamingOpenAlPlayer.getInstance().stop(PREVIEW_AUDIO_KEY);
                            audioStarted = false;
                        } else {
                            lastTickNanos = System.nanoTime();
                        }
                    }
            ).bounds(cx - 60, top + 200, 120, 18).build());

            this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
                    .bounds(cx + 70, top + 200, 120, 18).build());
            return;
        }

        ServerEntry entry = ClientNetworkDirectory.getServer(serverId);
        boolean isOwner = isLocalOwner(entry);
        boolean unlocked = isLibraryUnlocked(entry);

        // Mode Toggle Row (top + 28)
        Button pubBtn = Button.builder(
                Component.literal(publicMode ? "[Public Mode]" : "Public Mode"),
                b -> {
                    publicMode = true;
                    page = 0;
                    init();
                }
        ).bounds(cx - 190, top + 28, 140, 18).build();
        pubBtn.active = !publicMode;
        this.addRenderableWidget(pubBtn);

        Button privBtn = Button.builder(
                Component.literal(!publicMode ? "[Private Library]" : "Private Library"),
                b -> {
                    publicMode = false;
                    page = 0;
                    init();
                }
        ).bounds(cx - 46, top + 28, 156, 18).build();
        privBtn.active = publicMode;
        this.addRenderableWidget(privBtn);

        this.addRenderableWidget(Button.builder(Component.literal("< Back"), b -> {
            stopPreview();
            if (minecraft != null) minecraft.setScreen(parent);
        }).bounds(cx + 114, top + 28, 76, 18).build());

        // Action / Password Row (top + 49)
        if (!publicMode && !unlocked) {
            this.libraryPasswordBox = new EditBox(this.font, cx - 190, top + 49, 240, 18, Component.literal("Server Password"));
            this.libraryPasswordBox.setMaxLength(32);
            this.libraryPasswordBox.setValue(savedPasswordInput);
            this.libraryPasswordBox.setHint(Component.literal("Enter Server password to unlock..."));
            this.addRenderableWidget(this.libraryPasswordBox);

            this.addRenderableWidget(Button.builder(Component.literal("Unlock Library"), b -> {
                savedPasswordInput = libraryPasswordBox.getValue();
                serverPassword = savedPasswordInput;
                ClientPlayNetworking.send(new ServerLibraryActionC2SPayload(
                        serverId,
                        ServerLibraryActionC2SPayload.ACTION_UNLOCK_LIBRARY,
                        Optional.empty(),
                        Optional.ofNullable(deviceId),
                        savedPasswordInput
                ));
            }).bounds(cx + 54, top + 49, 136, 18).build());
        } else {
            this.libraryPasswordBox = null;
            if (!publicMode && unlocked) {
                if (mode == BrowserMode.MONITOR && hasFlashDrive && blockPos != null) {
                    this.addRenderableWidget(Button.builder(Component.literal("Upload Drive Clip (Private)"), b -> {
                        ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
                                blockPos, UpdateMonitorC2SPayload.ACTION_UPLOAD_DRIVE_TO_SERVER,
                                Optional.empty(), Optional.empty(), -1, false, true
                        ));
                        statusMessage = "Uploading Monitor Flash Drive clip...";
                        statusError = false;
                    }).bounds(cx - 190, top + 49, 220, 18).build());
                } else if (mode == BrowserMode.VIDEO_CAMERA && hasFlashDrive && hand != null) {
                    this.addRenderableWidget(Button.builder(Component.literal("Upload Current Clip (Private)"), b -> {
                        ClientPlayNetworking.send(new VideoCameraActionC2SPayload(
                                hand.ordinal(), VideoCameraActionC2SPayload.ACTION_UPLOAD_CLIP_TO_SERVER,
                                -1, VideoFilter.NONE, AudioFilter.NONE, 1.0f, 1.0f, 1.0f,
                                0, 0, 0, false, ""
                        ));
                        statusMessage = "Uploading clip to Private Library...";
                        statusError = false;
                    }).bounds(cx - 190, top + 49, 220, 18).build());
                } else if (mode == BrowserMode.SERVER_OWNER && blockPos != null) {
                    boolean autoDel = entry != null && entry.autoDeleteOldest;
                    this.addRenderableWidget(Button.builder(
                            Component.literal("Auto-Del Oldest: " + (autoDel ? "ON" : "OFF")),
                            b -> ClientPlayNetworking.send(new UpdateServerC2SPayload(
                                    blockPos, UpdateServerC2SPayload.ACTION_TOGGLE_AUTO_DELETE, -1, "", Optional.empty(), serverPassword
                            ))
                    ).bounds(cx - 190, top + 49, 220, 18).build());
                }
            }
        }

        // Hide unpublished videos if in locked Private Library and viewer is not owner
        boolean canShowList = publicMode || unlocked || isOwner;
        List<ServerVideoEntry> videos = new ArrayList<>();
        if (canShowList && entry != null && entry.storedVideos != null) {
            for (ServerVideoEntry v : entry.storedVideos) {
                if (publicMode) {
                    if (v.published) videos.add(v);
                } else {
                    videos.add(v);
                }
            }
        }

        // Paginated video list (4 rows per page)
        int perPage = 4;
        int maxPage = Math.max(0, (videos.size() - 1) / perPage);
        page = Math.max(0, Math.min(maxPage, page));
        int listTop = top + 72;
        for (int row = 0; row < perPage; row++) {
            int idx = page * perPage + row;
            if (idx >= videos.size()) break;
            ServerVideoEntry v = videos.get(idx);
            int ry = listTop + row * 27;

            String durStr = formatDuration(v.durationMs);
            String visTag = publicMode ? "" : (v.published ? "[PUB] " : "[PRIV] ");
            String title = v.title != null ? v.title : "Clip";
            if (title.length() > 16) title = title.substring(0, 13) + "...";
            String label = visTag + title + " (" + durStr + ")";

            if (!publicMode && unlocked) {
                this.addRenderableWidget(Button.builder(Component.literal(label), b -> startPreview(v))
                        .bounds(cx - 190, ry, 182, 20).build());

                boolean nextPub = !v.published;
                this.addRenderableWidget(Button.builder(
                        Component.literal(v.published ? "Unpub" : "Publish"),
                        b -> sendPublishToggle(v.mediaId, nextPub)
                ).bounds(cx - 4, ry, 58, 20).build());

                if (mode == BrowserMode.SERVER_OWNER && blockPos != null) {
                    this.addRenderableWidget(Button.builder(Component.literal("Watch"), b -> startPreview(v))
                            .bounds(cx + 58, ry, 62, 20).build());
                    this.addRenderableWidget(Button.builder(Component.literal("Delete"), b -> {
                        ClientPlayNetworking.send(new UpdateServerC2SPayload(
                                blockPos, UpdateServerC2SPayload.ACTION_DELETE_SERVER_VIDEO,
                                -1, "", Optional.of(v.mediaId), serverPassword
                        ));
                    }).bounds(cx + 124, ry, 66, 20).build());
                } else if (mode == BrowserMode.MONITOR && blockPos != null) {
                    this.addRenderableWidget(Button.builder(Component.literal("Play Mon"), b -> {
                        ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
                                blockPos, UpdateMonitorC2SPayload.ACTION_PLAY_SERVER_VIDEO,
                                Optional.empty(), Optional.empty(), -1, true, true, v.mediaId.toString() + "|" + v.title
                        ));
                        statusMessage = "Streaming " + v.title + " to Monitor!";
                        statusError = false;
                    }).bounds(cx + 58, ry, 132, 20).build());
                } else if (mode == BrowserMode.VIDEO_CAMERA && hand != null) {
                    this.addRenderableWidget(Button.builder(Component.literal("Watch"), b -> startPreview(v))
                            .bounds(cx + 58, ry, 62, 20).build());
                    this.addRenderableWidget(Button.builder(Component.literal("Save"), b -> {
                        ClientPlayNetworking.send(new VideoCameraActionC2SPayload(
                                hand.ordinal(), VideoCameraActionC2SPayload.ACTION_COPY_SERVER_VIDEO_TO_DRIVE,
                                -1, VideoFilter.NONE, AudioFilter.NONE, 1.0f, 1.0f, 1.0f,
                                0, 0, 0, false, v.mediaId.toString()
                        ));
                        statusMessage = "Copying " + v.title + " to Flash Drive...";
                        statusError = false;
                    }).bounds(cx + 124, ry, 66, 20).build());
                }
            } else {
                // Public Mode or Owner Read-Only View
                if (mode == BrowserMode.MONITOR && blockPos != null) {
                    this.addRenderableWidget(Button.builder(Component.literal(label), b -> startPreview(v))
                            .bounds(cx - 190, ry, 270, 20).build());
                    this.addRenderableWidget(Button.builder(Component.literal("Play Monitor"), b -> {
                        ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
                                blockPos, UpdateMonitorC2SPayload.ACTION_PLAY_SERVER_VIDEO,
                                Optional.empty(), Optional.empty(), -1, true, true, v.mediaId.toString() + "|" + v.title
                        ));
                        statusMessage = "Streaming " + v.title + " to Monitor!";
                        statusError = false;
                    }).bounds(cx + 84, ry, 106, 20).build());
                } else if (mode == BrowserMode.VIDEO_CAMERA && hand != null) {
                    this.addRenderableWidget(Button.builder(Component.literal(label), b -> startPreview(v))
                            .bounds(cx - 190, ry, 232, 20).build());
                    this.addRenderableWidget(Button.builder(Component.literal("Watch"), b -> startPreview(v))
                            .bounds(cx + 46, ry, 58, 20).build());
                    this.addRenderableWidget(Button.builder(Component.literal("Save Drive"), b -> {
                        ClientPlayNetworking.send(new VideoCameraActionC2SPayload(
                                hand.ordinal(), VideoCameraActionC2SPayload.ACTION_COPY_SERVER_VIDEO_TO_DRIVE,
                                -1, VideoFilter.NONE, AudioFilter.NONE, 1.0f, 1.0f, 1.0f,
                                0, 0, 0, false, v.mediaId.toString()
                        ));
                        statusMessage = "Copying " + v.title + " to Flash Drive...";
                        statusError = false;
                    }).bounds(cx + 108, ry, 82, 20).build());
                } else {
                    this.addRenderableWidget(Button.builder(Component.literal(label), b -> startPreview(v))
                            .bounds(cx - 190, ry, 300, 20).build());
                    this.addRenderableWidget(Button.builder(Component.literal("Watch"), b -> startPreview(v))
                            .bounds(cx + 114, ry, 76, 20).build());
                }
            }
        }

        // Footer Pagination
        this.addRenderableWidget(Button.builder(Component.literal("< Prev"), b -> {
            page = Math.max(0, page - 1);
            init();
        }).bounds(cx - 190, top + 188, 76, 18).build());

        this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
                .bounds(cx - 45, top + 188, 90, 18).build());

        this.addRenderableWidget(Button.builder(Component.literal("Next >"), b -> {
            page = Math.min(maxPage, page + 1);
            init();
        }).bounds(cx + 114, top + 188, 76, 18).build());
    }

    private void sendPublishToggle(UUID mediaId, boolean publish) {
        if (mode == BrowserMode.SERVER_OWNER && blockPos != null) {
            ClientPlayNetworking.send(new UpdateServerC2SPayload(
                    blockPos,
                    UpdateServerC2SPayload.ACTION_SET_VIDEO_PUBLISHED,
                    publish ? 1 : 0,
                    "",
                    Optional.of(mediaId),
                    serverPassword
            ));
        } else {
            ClientPlayNetworking.send(new ServerLibraryActionC2SPayload(
                    serverId,
                    publish ? ServerLibraryActionC2SPayload.ACTION_PUBLISH_VIDEO
                            : ServerLibraryActionC2SPayload.ACTION_UNPUBLISH_VIDEO,
                    Optional.of(mediaId),
                    Optional.ofNullable(deviceId),
                    serverPassword
            ));
        }
    }

    private void startPreview(ServerVideoEntry entry) {
        stopPreview();
        this.previewingEntry = entry;
        this.playing = true;
        this.playbackPosMs = 0L;
        this.lastTickNanos = System.nanoTime();
        this.currentFrameIdx = -1;
        this.audioStarted = false;
        Path p = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_VIDEO, entry.mediaId);
        if (!Files.isRegularFile(p)) {
            ClientMediaCache.requestIfMissing(MediaStorageManager.TYPE_VIDEO, entry.mediaId);
        }
        init();
    }

    private void stopPreview() {
        this.previewingEntry = null;
        this.playing = false;
        this.audioStarted = false;
        StreamingOpenAlPlayer.getInstance().stop(PREVIEW_AUDIO_KEY);
        if (reader != null) {
            try {
                reader.close();
            } catch (Exception ignored) {
            }
            reader = null;
        }
        if (frameTextureId != null && minecraft != null) {
            minecraft.getTextureManager().release(frameTextureId);
            frameTextureId = null;
            frameTexture = null;
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (ClientNetworkDirectory.getSnapshotVersion() != lastSnapshotVersion && previewingEntry == null) {
            init();
        }
        if (previewingEntry != null && reader == null) {
            Path p = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_VIDEO, previewingEntry.mediaId);
            if (Files.isRegularFile(p)) {
                try {
                    reader = McavReader.open(p);
                    playbackPosMs = 0L;
                    lastTickNanos = System.nanoTime();
                    currentFrameIdx = -1;
                } catch (Exception ignored) {
                }
            }
        }
    }

    @Override
    public void onLiveNetworkUpdate(@Nullable Boolean actionOk, @Nullable String feedbackMessage) {
        if (feedbackMessage != null && !feedbackMessage.isBlank()) {
            this.statusMessage = feedbackMessage;
            this.statusError = Boolean.FALSE.equals(actionOk);
        }
        if (previewingEntry == null) {
            init();
        }
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        int cx = this.width / 2;
        int top = Math.max(8, this.height / 2 - 128);
        gui.fill(cx - 202, top - 8, cx + 202, top + 236, 0xEE12151C);
        super.render(gui, mouseX, mouseY, partialTick);

        ServerEntry entry = ClientNetworkDirectory.getServer(serverId);
        String srvName = entry != null ? entry.name : "Server";
        String modeTag = publicMode ? " [Public Mode]" : " [Private Library]";
        gui.drawCenteredString(this.font, srvName + modeTag, cx, top + 1, 0xFFFFFFFF);

        if (previewingEntry != null) {
            String title = previewingEntry.title + " (" + formatDuration(previewingEntry.durationMs) + ")";
            gui.drawCenteredString(this.font, title, cx, top + 15, 0xFF66EEFF);
            advanceAndRenderPreview(gui, cx, top + 30);
            return;
        }

        if (entry == null || entry.hardDriveTier() == null) {
            gui.drawCenteredString(this.font, "No Hard Drive Module installed on Server", cx, top + 14, 0xFFFF6666);
        } else {
            HardDriveTier hd = entry.hardDriveTier();
            int totalStored = entry.storedVideos != null ? entry.storedVideos.size() : 0;
            String capLine = "HDD: " + hd.getDisplayName() + " | Used: "
                    + formatDuration(entry.usedStorageDurationMs()) + " / "
                    + formatDuration(entry.maxStorageDurationMs())
                    + " (" + totalStored + " visible)";
            gui.drawCenteredString(this.font, capLine, cx, top + 14, 0xFF88FFAA);
        }

        boolean isOwner = isLocalOwner(entry);
        boolean unlocked = isLibraryUnlocked(entry);
        if (!publicMode && !unlocked) {
            if (!isOwner) {
                gui.drawCenteredString(this.font, "Library Locked — Enter the Server Password", cx, top + 114, 0xFFFFCC66);
                gui.drawCenteredString(this.font, "to view private videos & publish manually.", cx, top + 128, 0xFFAAAAAA);
            } else {
                gui.drawCenteredString(this.font, "Owner View — Enter Server Password to Publish/Delete", cx, top + 206, 0xFFFFCC66);
            }
        } else if (entry != null) {
            int visibleCount = 0;
            if (entry.storedVideos != null) {
                for (ServerVideoEntry v : entry.storedVideos) {
                    if (!publicMode || v.published) visibleCount++;
                }
            }
            if (visibleCount == 0) {
                String emptyMsg = publicMode
                        ? "No public videos published yet. Publish from Private Library."
                        : "No videos stored in Private Library yet.";
                gui.drawCenteredString(this.font, emptyMsg, cx, top + 120, 0xFFAAAAAA);
            }
        }

        if (!statusMessage.isEmpty()) {
            gui.drawCenteredString(this.font, statusMessage, cx, top + 219, statusError ? 0xFFFF6666 : 0xFFAAFFAA);
        }
    }

    private void advanceAndRenderPreview(GuiGraphics gui, int cx, int vy) {
        int vw = 280;
        int vh = 158;
        int vx = cx - vw / 2;
        gui.fill(vx - 1, vy - 1, vx + vw + 1, vy + vh + 1, 0xFF000000);

        if (reader == null) {
            gui.drawCenteredString(this.font, "Downloading video from Server...", cx, vy + vh / 2 - 4, 0xFFAAAAAA);
            return;
        }

        if (playing) {
            long now = System.nanoTime();
            long dt = Math.max(0L, (now - lastTickNanos) / 1_000_000L);
            lastTickNanos = now;
            playbackPosMs += dt;
            long dur = Math.max(1L, reader.getHeader().durationMs());
            if (playbackPosMs >= dur) {
                playbackPosMs = 0L;
                audioStarted = false;
            }
            if (!audioStarted && reader.getHeader().hasAudio() && reader.getHeader().audioTier() != null) {
                audioStarted = true;
                StreamingOpenAlPlayer.getInstance().playMcavAudio(
                        PREVIEW_AUDIO_KEY, reader.getAudioChunks(),
                        reader.getHeader().audioTier(), AudioFilter.NONE, 0, false,
                        1.0f, false, playbackPosMs, null
                );
            }
        } else {
            lastTickNanos = System.nanoTime();
        }

        int idx = reader.findFrameIndexForTimestamp(playbackPosMs);
        if (idx >= 0 && idx != currentFrameIdx) {
            try {
                DecodedFrame frame = reader.readFrame(idx, 320, 180);
                if (frame != null) {
                    currentFrameIdx = idx;
                    int[] pixels = VideoFilterProcessor.apply(
                            frame.argbPixels(), frame.width(), frame.height(),
                            VideoFilter.NONE, 1.0f, 1.0f, 1.0f, false, idx
                    );
                    if (frameTexture == null || frameTexture.getPixels() == null
                            || frameTexture.getPixels().getWidth() != frame.width()
                            || frameTexture.getPixels().getHeight() != frame.height()) {
                        if (frameTextureId != null && minecraft != null) {
                            minecraft.getTextureManager().release(frameTextureId);
                        }
                        NativeImage img = new NativeImage(frame.width(), frame.height(), false);
                        writePixels(img, pixels, frame.width(), frame.height());
                        frameTextureId = MediaCraftMod.id("dynamic/server_browser_preview");
                        frameTexture = new DynamicTexture(() -> "mediacraft_server_preview", img);
                        Minecraft.getInstance().getTextureManager().register(frameTextureId, frameTexture);
                    } else {
                        writePixels(frameTexture.getPixels(), pixels, frame.width(), frame.height());
                        frameTexture.upload();
                    }
                }
            } catch (Exception ignored) {
            }
        }

        if (frameTextureId != null) {
            gui.blit(RenderPipelines.GUI_TEXTURED, frameTextureId, vx, vy, 0.0F, 0.0F, vw, vh, vw, vh);
        }
    }

    private static void writePixels(NativeImage img, int[] argb, int w, int h) {
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                img.setPixel(x, y, argb[row + x]);
            }
        }
    }

    private static String formatDuration(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        return (sec / 60L) + ":" + String.format("%02d", sec % 60L);
    }

    @Override
    public void removed() {
        stopPreview();
        super.removed();
    }

    @Override
    public void onClose() {
        stopPreview();
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
