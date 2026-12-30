package com.github.gtexpert.blpc.common;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.FMLCommonHandler;

import com.github.gtexpert.blpc.api.party.Party;
import com.github.gtexpert.blpc.common.chunk.ChunkManagerData;
import com.github.gtexpert.blpc.common.chunk.ClaimedChunkData;
import com.github.gtexpert.blpc.common.chunk.TicketManager;
import com.github.gtexpert.blpc.common.party.PartyManagerData;
import com.github.gtexpert.blpc.common.waypoint.PartyWaypointData;
import com.github.gtexpert.blpc.common.waypoint.WaypointManagerData;

/**
 * File-based persistence handler for BLPC data.
 * <p>
 * Data is stored in {@code world/data/blpc/} following the FTB Lib pattern:
 *
 * <pre>
 * data/blpc/
 * ├── config.dat          — metadata (migration flag, BQu link flags)
 * ├── backup/
 * │   ├── parties/        — most recent backup of parties/
 * │   ├── claims/         — most recent backup of claims/
 * │   ├── waypoints/      — most recent backup of waypoints/
 * │   └── config.dat
 * ├── parties/
 * │   └── &lt;id&gt;.dat       — per-party NBT (gzip compressed)
 * └── claims/
 *     ├── global.dat      — claims from players without a party
 *     └── &lt;id&gt;.dat       — per-party claims
 * </pre>
 *
 * Loaded on {@code FMLServerStartingEvent}, saved on {@code FMLServerStoppingEvent}
 * and {@code WorldEvent.Save}. An unreadable file is kept as {@code *.corrupt-<time>} and restored from
 * {@code backup/}; see {@link SafeFiles}.
 * Data from the former {@code world/betterlink/pc/} location is moved here on the first start.
 */
public class BLPCSaveHandler {

    public static final BLPCSaveHandler INSTANCE = new BLPCSaveHandler();

    private File dataDir;
    private File partiesDir;
    private File claimsDir;
    private File waypointsDir;
    private volatile boolean dirty = false;

    private BLPCSaveHandler() {}

    public void markDirty() {
        dirty = true;
    }

    public synchronized void saveIfDirty() {
        if (dirty) saveAll();
    }

    public void initWorldDir(MinecraftServer server) {
        File worldDir = server.getEntityWorld().getSaveHandler().getWorldDirectory();
        var target = new File(worldDir, "data/blpc");
        // Stays null if the migration fails, so no later save writes empty data.
        dataDir = null;
        SafeFiles.moveDir(new File(worldDir, "betterlink/pc"), target);
        dataDir = target;
        partiesDir = new File(dataDir, "parties");
        claimsDir = new File(dataDir, "claims");
        waypointsDir = new File(dataDir, "waypoints");
        dataDir.mkdirs();
        partiesDir.mkdirs();
        claimsDir.mkdirs();
        waypointsDir.mkdirs();
    }

    // --- Config ---

    public void loadConfig(PartyManagerData data) {
        var file = new File(dataDir, "config.dat");
        if (!file.exists()) return;
        SafeFiles.load(file, backup("config.dat"), nbt -> {
            if (parseList(nbt, "bquLinked", BLPCSaveHandler::withUuid) == null) return null;
            data.readConfigNBT(nbt);
            return true;
        });
    }

    public boolean saveConfig(PartyManagerData data) {
        NBTTagCompound nbt = new NBTTagCompound();
        data.writeConfigNBT(nbt);
        return SafeFiles.save(new File(dataDir, "config.dat"), backup("config.dat"), nbt);
    }

    private File backup(String path) {
        return new File(dataDir, "backup/" + path);
    }

    // --- Parties (one file per party) ---

    public void loadParties(PartyManagerData data) {
        for (File file : SafeFiles.datFiles(partiesDir)) {
            Party party = SafeFiles.load(file, backup("parties/" + file.getName()),
                    BLPCSaveHandler::parseParty);
            if (party != null) data.addParty(party);
        }
    }

    public boolean saveParties(PartyManagerData data) {
        Map<String, NBTTagCompound> files = new HashMap<>();
        for (Party party : data.getAllParties()) {
            files.put(party.getPartyId().toString(), party.toNBT());
        }
        return SafeFiles.saveDir(partiesDir, backup("parties"), files);
    }

    // --- Claims (per-party files) ---

    public void loadClaims(ChunkManagerData data) {
        for (File file : SafeFiles.datFiles(claimsDir)) {
            List<ClaimedChunkData> claims = SafeFiles.load(file, backup("claims/" + file.getName()),
                    BLPCSaveHandler::parseClaims);
            if (claims == null) continue;
            for (ClaimedChunkData claim : claims) {
                data.setClaim(claim.x, claim.z, claim.dim, claim.ownerUUID, claim.ownerName, claim.partyName,
                        claim.isForceLoaded);
            }
        }
    }

    public boolean saveClaims(ChunkManagerData chunkData, PartyManagerData partyData) {
        Map<UUID, NBTTagList> partyLists = new HashMap<>();
        NBTTagList globalList = new NBTTagList();

        for (ClaimedChunkData claim : chunkData.getAllClaims()) {
            Party party = partyData.getPartyByPlayer(claim.ownerUUID);
            if (party != null) {
                partyLists.computeIfAbsent(party.getPartyId(), k -> new NBTTagList()).appendTag(claim.toNBT());
            } else {
                globalList.appendTag(claim.toNBT());
            }
        }

        Map<String, NBTTagCompound> files = new HashMap<>();
        if (globalList.tagCount() > 0) files.put("global", wrap("claims", globalList));
        partyLists.forEach((id, list) -> files.put(id.toString(), wrap("claims", list)));
        return SafeFiles.saveDir(claimsDir, backup("claims"), files);
    }

    private static NBTTagCompound wrap(String key, NBTTagList list) {
        NBTTagCompound nbt = new NBTTagCompound();
        nbt.setTag(key, list);
        return nbt;
    }

    // --- Waypoints (per-party files) ---

    public void loadWaypoints(WaypointManagerData data) {
        for (File file : SafeFiles.datFiles(waypointsDir)) {
            String baseName = file.getName().substring(0, file.getName().length() - ".dat".length());
            UUID partyId;
            try {
                partyId = UUID.fromString(baseName);
            } catch (IllegalArgumentException e) {
                // Renamed so the next save does not delete it as stale.
                ModLog.IO.error("Invalid party id in waypoint file name: {}", file.getName());
                var aside = new File(file.getPath() + ".invalid-" + System.currentTimeMillis());
                try {
                    Files.move(file.toPath(), aside.toPath());
                } catch (IOException io) {
                    throw new UncheckedIOException("Cannot move aside " + file, io);
                }
                continue;
            }
            List<PartyWaypointData> list = SafeFiles.load(file, backup("waypoints/" + file.getName()),
                    BLPCSaveHandler::parseWaypoints);
            if (list == null) continue;
            Map<String, PartyWaypointData> waypoints = new HashMap<>();
            for (PartyWaypointData waypoint : list) {
                waypoints.put(waypoint.waypointId, waypoint);
            }
            data.loadParty(partyId, waypoints);
        }
    }

    public boolean saveWaypoints(WaypointManagerData data) {
        Map<String, NBTTagCompound> files = new HashMap<>();
        for (Map.Entry<UUID, Map<String, PartyWaypointData>> entry : data.getAllForSave().entrySet()) {
            if (entry.getValue().isEmpty()) continue;
            NBTTagList list = new NBTTagList();
            for (PartyWaypointData waypoint : entry.getValue().values()) {
                list.appendTag(waypoint.toNBT());
            }
            files.put(entry.getKey().toString(), wrap("waypoints", list));
        }
        return SafeFiles.saveDir(waypointsDir, backup("waypoints"), files);
    }

    // --- Content validation: a rejected file is recovered from its backup ---

    @Nullable
    static Party parseParty(NBTTagCompound nbt) {
        return parseList(nbt, "members", BLPCSaveHandler::withUuid) == null ? null : Party.fromNBT(nbt);
    }

    @Nullable
    static List<ClaimedChunkData> parseClaims(NBTTagCompound nbt) {
        return parseList(nbt, "claims",
                tag -> tag.hasKey("x", Constants.NBT.TAG_INT) && tag.hasKey("z", Constants.NBT.TAG_INT) ?
                        ClaimedChunkData.fromNBT(tag) : null);
    }

    @Nullable
    static List<PartyWaypointData> parseWaypoints(NBTTagCompound nbt) {
        return parseList(nbt, "waypoints",
                tag -> tag.hasKey("id", Constants.NBT.TAG_STRING) ? PartyWaypointData.fromNBT(tag) : null);
    }

    @Nullable
    private static NBTTagCompound withUuid(NBTTagCompound tag) {
        return tag.hasUniqueId("uuid") ? tag : null;
    }

    /**
     * {@code getTagList} returns an empty list for a missing or mistyped key, so both are checked here.
     *
     * @return {@code null} if {@code key} is not a list of compounds or {@code parser} rejects an entry
     */
    @Nullable
    private static <T> List<T> parseList(NBTTagCompound nbt, String key, Function<NBTTagCompound, T> parser) {
        if (!(nbt.getTag(key) instanceof NBTTagList list)) return null;
        if (list.tagCount() > 0 && list.getTagType() != Constants.NBT.TAG_COMPOUND) return null;
        List<T> result = new ArrayList<>();
        for (int i = 0; i < list.tagCount(); i++) {
            T value = parser.apply(list.getCompoundTagAt(i));
            if (value == null) return null;
            result.add(value);
        }
        return result;
    }

    // --- Full save/load ---

    public synchronized void loadAll(MinecraftServer server) {
        initWorldDir(server);
        ChunkManagerData.reset();
        PartyManagerData.reset();
        WaypointManagerData.reset();
        TicketManager.reset();
        PartyManagerData partyData = PartyManagerData.getInstance();
        ChunkManagerData chunkData = ChunkManagerData.getInstance();
        WaypointManagerData waypointData = WaypointManagerData.getInstance();
        try {
            loadConfig(partyData);
            loadParties(partyData);
            loadClaims(chunkData);
            loadWaypoints(waypointData);
        } catch (RuntimeException e) {
            // A partially loaded state must not be saved over the files.
            dataDir = null;
            throw e;
        }
    }

    public synchronized void saveAll() {
        // Cleared first so a markDirty() during the save is not lost.
        dirty = false;
        boolean saved = false;
        try {
            saved = saveAllInternal();
        } finally {
            if (!saved) dirty = true;
        }
    }

    private boolean saveAllInternal() {
        MinecraftServer server = FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server == null || dataDir == null) return true;
        PartyManagerData partyData = PartyManagerData.getInstance();
        ChunkManagerData chunkData = ChunkManagerData.getInstance();
        // Non-short-circuit: one failing category must not stop the others from being saved.
        return saveConfig(partyData) & saveParties(partyData) &
                saveWaypoints(WaypointManagerData.getInstance()) & saveClaims(chunkData, partyData);
    }
}
