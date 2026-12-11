package com.flopper.mediacraft.village;

import com.flopper.mediacraft.MediaCraftMod;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Persistent server-side state storing Advanced Village bounds, restricted trespassing zones
 * (apartment rooms and datacenter), protected MediaCraft infrastructure, and deferred device wiring.
 */
public final class AdvancedVillageState {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final AdvancedVillageState INSTANCE = new AdvancedVillageState();

    private final Map<UUID, VillageRecord> villages = new ConcurrentHashMap<>();
    @Nullable
    private Path storagePath;

    private AdvancedVillageState() {
    }

    public static AdvancedVillageState get() {
        return INSTANCE;
    }

    public synchronized void clearMemory() {
        villages.clear();
        storagePath = null;
    }

    public synchronized void loadForWorld(Path worldRoot) {
        villages.clear();
        Path dir = worldRoot.resolve("mediacraft");
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            MediaCraftMod.LOGGER.warn("Failed creating mediacraft village directory", e);
        }
        storagePath = dir.resolve("villages_state.json");
        if (!Files.exists(storagePath)) {
            return;
        }
        try (Reader reader = Files.newBufferedReader(storagePath, StandardCharsets.UTF_8)) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (!parsed.isJsonObject()) {
                return;
            }
            JsonObject root = parsed.getAsJsonObject();
            if (root.has("villages") && root.get("villages").isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray("villages")) {
                    if (el.isJsonObject()) {
                        VillageRecord record = VillageRecord.fromJson(el.getAsJsonObject());
                        if (record != null) {
                            villages.put(record.villageId, record);
                        }
                    }
                }
            }
        } catch (Exception e) {
            MediaCraftMod.LOGGER.warn("Failed reading villages_state.json", e);
        }
    }

    public synchronized void saveToDisk() {
        if (storagePath == null) {
            return;
        }
        JsonObject root = new JsonObject();
        JsonArray arr = new JsonArray();
        for (VillageRecord v : villages.values()) {
            arr.add(v.toJson());
        }
        root.add("villages", arr);
        try (Writer writer = Files.newBufferedWriter(storagePath, StandardCharsets.UTF_8)) {
            GSON.toJson(root, writer);
        } catch (IOException e) {
            MediaCraftMod.LOGGER.warn("Failed writing villages_state.json", e);
        }
    }

    public void registerVillage(VillageRecord record) {
        villages.put(record.villageId, record);
        saveToDisk();
    }

    public Collection<VillageRecord> getVillages() {
        return Collections.unmodifiableCollection(villages.values());
    }

    @Nullable
    public VillageRecord getVillage(UUID id) {
        return id != null ? villages.get(id) : null;
    }

    @Nullable
    public VillageRecord findVillageAt(Identifier dim, BlockPos pos) {
        for (VillageRecord v : villages.values()) {
            if (v.dimension.equals(dim) && v.contains(pos)) {
                return v;
            }
        }
        return null;
    }

    @Nullable
    public VillageRecord findNearestVillage(Identifier dim, BlockPos pos, int maxDistSq) {
        VillageRecord best = null;
        int bestDistSq = maxDistSq;
        for (VillageRecord v : villages.values()) {
            if (!v.dimension.equals(dim)) {
                continue;
            }
            int cx = (v.minX + v.maxX) / 2;
            int cy = (v.minY + v.maxY) / 2;
            int cz = (v.minZ + v.maxZ) / 2;
            int dx = pos.getX() - cx;
            int dy = pos.getY() - cy;
            int dz = pos.getZ() - cz;
            int distSq = dx * dx + dy * dy + dz * dz;
            if (distSq <= bestDistSq) {
                bestDistSq = distSq;
                best = v;
            }
        }
        return best;
    }

    public static final class ZoneBox {
        public final String kind;
        public final int minX, minY, minZ, maxX, maxY, maxZ;

        public ZoneBox(String kind, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            this.kind = kind;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
        }

        public boolean contains(BlockPos pos) {
            return pos.getX() >= minX && pos.getX() <= maxX
                    && pos.getY() >= minY && pos.getY() <= maxY
                    && pos.getZ() >= minZ && pos.getZ() <= maxZ;
        }

        JsonObject toJson() {
            JsonObject o = new JsonObject();
            o.addProperty("kind", kind);
            o.addProperty("minX", minX);
            o.addProperty("minY", minY);
            o.addProperty("minZ", minZ);
            o.addProperty("maxX", maxX);
            o.addProperty("maxY", maxY);
            o.addProperty("maxZ", maxZ);
            return o;
        }

        @Nullable
        static ZoneBox fromJson(JsonObject o) {
            if (!o.has("kind")) {
                return null;
            }
            return new ZoneBox(
                    o.get("kind").getAsString(),
                    o.get("minX").getAsInt(),
                    o.get("minY").getAsInt(),
                    o.get("minZ").getAsInt(),
                    o.get("maxX").getAsInt(),
                    o.get("maxY").getAsInt(),
                    o.get("maxZ").getAsInt()
            );
        }
    }

    public static final class CameraSetup {
        public final BlockPos pos;
        public final String name;
        public final float pitch;
        public boolean wired;

        public CameraSetup(BlockPos pos, String name, float pitch) {
            this.pos = pos;
            this.name = name;
            this.pitch = pitch;
        }

        JsonObject toJson() {
            JsonObject o = new JsonObject();
            o.addProperty("x", pos.getX());
            o.addProperty("y", pos.getY());
            o.addProperty("z", pos.getZ());
            o.addProperty("name", name);
            o.addProperty("pitch", pitch);
            o.addProperty("wired", wired);
            return o;
        }

        static CameraSetup fromJson(JsonObject o) {
            CameraSetup setup = new CameraSetup(
                    new BlockPos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt()),
                    o.get("name").getAsString(),
                    o.get("pitch").getAsFloat()
            );
            setup.wired = o.has("wired") && o.get("wired").getAsBoolean();
            return setup;
        }
    }

    public static final class MonitorSetup {
        public final BlockPos monitorPos;
        public final BlockPos cameraPos;
        public final String label;
        public boolean wired;

        public MonitorSetup(BlockPos monitorPos, BlockPos cameraPos, String label) {
            this.monitorPos = monitorPos;
            this.cameraPos = cameraPos;
            this.label = label;
        }

        JsonObject toJson() {
            JsonObject o = new JsonObject();
            o.addProperty("mx", monitorPos.getX());
            o.addProperty("my", monitorPos.getY());
            o.addProperty("mz", monitorPos.getZ());
            o.addProperty("cx", cameraPos.getX());
            o.addProperty("cy", cameraPos.getY());
            o.addProperty("cz", cameraPos.getZ());
            o.addProperty("label", label);
            o.addProperty("wired", wired);
            return o;
        }

        static MonitorSetup fromJson(JsonObject o) {
            MonitorSetup setup = new MonitorSetup(
                    new BlockPos(o.get("mx").getAsInt(), o.get("my").getAsInt(), o.get("mz").getAsInt()),
                    new BlockPos(o.get("cx").getAsInt(), o.get("cy").getAsInt(), o.get("cz").getAsInt()),
                    o.get("label").getAsString()
            );
            setup.wired = o.has("wired") && o.get("wired").getAsBoolean();
            return setup;
        }
    }

    public static final class VillageRecord {
        public final UUID villageId;
        public final Identifier dimension;
        public final int minX, minY, minZ, maxX, maxY, maxZ;
        public final BlockPos serverPos;
        @Nullable
        public final BlockPos wapPos;
        public final List<ZoneBox> restrictedZones = new ArrayList<>();
        public final List<CameraSetup> cameras = new ArrayList<>();
        public final List<MonitorSetup> monitors = new ArrayList<>();
        public final List<BlockPos> technicianPositions = new ArrayList<>();
        public final Set<Long> protectedMediaBlocks = Collections.synchronizedSet(new HashSet<>());
        public boolean serverWired = false;
        public boolean wapWired = false;
        public boolean mayorVerified = false;
        public boolean techniciansVerified = false;
        @Nullable
        public BlockPos mayorPos;
        @Nullable
        public UUID datacenterServerId;

        public VillageRecord(
                UUID villageId,
                Identifier dimension,
                int minX, int minY, int minZ,
                int maxX, int maxY, int maxZ,
                BlockPos serverPos,
                @Nullable BlockPos wapPos
        ) {
            this.villageId = villageId;
            this.dimension = dimension;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
            this.serverPos = serverPos;
            this.wapPos = wapPos;
        }

        public boolean contains(BlockPos pos) {
            return pos.getX() >= minX && pos.getX() <= maxX
                    && pos.getY() >= minY && pos.getY() <= maxY
                    && pos.getZ() >= minZ && pos.getZ() <= maxZ;
        }

        public boolean isRestrictedZone(BlockPos pos) {
            for (ZoneBox zone : restrictedZones) {
                if (zone.contains(pos)) {
                    return true;
                }
            }
            return false;
        }

        public boolean isProtectedMediaBlock(BlockPos pos) {
            return protectedMediaBlocks.contains(pos.asLong());
        }

        public void addProtectedMediaBlock(BlockPos pos) {
            protectedMediaBlocks.add(pos.asLong());
        }

        JsonObject toJson() {
            JsonObject o = new JsonObject();
            o.addProperty("villageId", villageId.toString());
            o.addProperty("dimension", dimension.toString());
            o.addProperty("minX", minX);
            o.addProperty("minY", minY);
            o.addProperty("minZ", minZ);
            o.addProperty("maxX", maxX);
            o.addProperty("maxY", maxY);
            o.addProperty("maxZ", maxZ);
            o.addProperty("sx", serverPos.getX());
            o.addProperty("sy", serverPos.getY());
            o.addProperty("sz", serverPos.getZ());
            if (wapPos != null) {
                o.addProperty("wx", wapPos.getX());
                o.addProperty("wy", wapPos.getY());
                o.addProperty("wz", wapPos.getZ());
            }
            o.addProperty("serverWired", serverWired);
            o.addProperty("wapWired", wapWired);
            o.addProperty("mayorVerified", mayorVerified);
            o.addProperty("techniciansVerified", techniciansVerified);
            if (mayorPos != null) {
                o.addProperty("mxp", mayorPos.getX());
                o.addProperty("myp", mayorPos.getY());
                o.addProperty("mzp", mayorPos.getZ());
            }
            if (datacenterServerId != null) {
                o.addProperty("datacenterServerId", datacenterServerId.toString());
            }
            JsonArray techArr = new JsonArray();
            for (BlockPos tp : technicianPositions) {
                JsonObject to = new JsonObject();
                to.addProperty("x", tp.getX());
                to.addProperty("y", tp.getY());
                to.addProperty("z", tp.getZ());
                techArr.add(to);
            }
            o.add("technicianPositions", techArr);
            JsonArray zonesArr = new JsonArray();
            for (ZoneBox z : restrictedZones) {
                zonesArr.add(z.toJson());
            }
            o.add("restrictedZones", zonesArr);

            JsonArray camArr = new JsonArray();
            for (CameraSetup c : cameras) {
                camArr.add(c.toJson());
            }
            o.add("cameras", camArr);

            JsonArray monArr = new JsonArray();
            for (MonitorSetup m : monitors) {
                monArr.add(m.toJson());
            }
            o.add("monitors", monArr);

            JsonArray protArr = new JsonArray();
            synchronized (protectedMediaBlocks) {
                for (Long packed : protectedMediaBlocks) {
                    protArr.add(packed);
                }
            }
            o.add("protectedMediaBlocks", protArr);
            return o;
        }

        @Nullable
        static VillageRecord fromJson(JsonObject o) {
            try {
                UUID id = UUID.fromString(o.get("villageId").getAsString());
                Identifier dim = Identifier.parse(o.get("dimension").getAsString());
                BlockPos sPos = new BlockPos(o.get("sx").getAsInt(), o.get("sy").getAsInt(), o.get("sz").getAsInt());
                BlockPos wPos = o.has("wx") ? new BlockPos(o.get("wx").getAsInt(), o.get("wy").getAsInt(), o.get("wz").getAsInt()) : null;
                VillageRecord rec = new VillageRecord(
                        id, dim,
                        o.get("minX").getAsInt(), o.get("minY").getAsInt(), o.get("minZ").getAsInt(),
                        o.get("maxX").getAsInt(), o.get("maxY").getAsInt(), o.get("maxZ").getAsInt(),
                        sPos, wPos
                );
                rec.serverWired = o.has("serverWired") && o.get("serverWired").getAsBoolean();
                rec.wapWired = o.has("wapWired") && o.get("wapWired").getAsBoolean();
                rec.mayorVerified = o.has("mayorVerified") && o.get("mayorVerified").getAsBoolean();
                rec.techniciansVerified = o.has("techniciansVerified") && o.get("techniciansVerified").getAsBoolean();
                if (o.has("mxp")) {
                    rec.mayorPos = new BlockPos(o.get("mxp").getAsInt(), o.get("myp").getAsInt(), o.get("mzp").getAsInt());
                }
                if (o.has("technicianPositions")) {
                    for (JsonElement el : o.getAsJsonArray("technicianPositions")) {
                        JsonObject to = el.getAsJsonObject();
                        rec.technicianPositions.add(new BlockPos(to.get("x").getAsInt(), to.get("y").getAsInt(), to.get("z").getAsInt()));
                    }
                }
                if (o.has("datacenterServerId")) {
                    rec.datacenterServerId = UUID.fromString(o.get("datacenterServerId").getAsString());
                }
                if (o.has("restrictedZones")) {
                    for (JsonElement el : o.getAsJsonArray("restrictedZones")) {
                        ZoneBox z = ZoneBox.fromJson(el.getAsJsonObject());
                        if (z != null) {
                            rec.restrictedZones.add(z);
                        }
                    }
                }
                if (o.has("cameras")) {
                    for (JsonElement el : o.getAsJsonArray("cameras")) {
                        rec.cameras.add(CameraSetup.fromJson(el.getAsJsonObject()));
                    }
                }
                if (o.has("monitors")) {
                    for (JsonElement el : o.getAsJsonArray("monitors")) {
                        rec.monitors.add(MonitorSetup.fromJson(el.getAsJsonObject()));
                    }
                }
                if (o.has("protectedMediaBlocks")) {
                    for (JsonElement el : o.getAsJsonArray("protectedMediaBlocks")) {
                        rec.protectedMediaBlocks.add(el.getAsLong());
                    }
                }
                return rec;
            } catch (Exception e) {
                return null;
            }
        }
    }
}
