package com.github.gtexpert.blpc.common;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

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
        if (!dirty) return;
        dirty = false;
        if (!saveAllInternal()) dirty = true;
    }

    public void initWorldDir(MinecraftServer server) {
        File worldDir = server.getEntityWorld().getSaveHandler().getWorldDirectory();
        File target = new File(worldDir, "data/blpc");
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
        File file = new File(dataDir, "config.dat");
        if (!file.exists()) return;
        SafeFiles.load(file, backup("config.dat"), nbt -> {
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
            Party party = SafeFiles.load(file, backup("parties/" + file.getName()), Party::fromNBT);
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
            NBTTagList list = SafeFiles.load(file, backup("claims/" + file.getName()),
                    nbt -> nbt.getTagList("claims", Constants.NBT.TAG_COMPOUND));
            if (list == null) continue;
            for (int i = 0; i < list.tagCount(); i++) {
                ClaimedChunkData claim = ClaimedChunkData.fromNBT(list.getCompoundTagAt(i));
                if (claim == null) continue;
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
                file.renameTo(new File(file.getPath() + ".invalid"));
                continue;
            }
            NBTTagList list = SafeFiles.load(file, backup("waypoints/" + file.getName()),
                    nbt -> nbt.getTagList("waypoints", Constants.NBT.TAG_COMPOUND));
            if (list == null) continue;
            Map<String, PartyWaypointData> waypoints = new HashMap<>();
            for (int i = 0; i < list.tagCount(); i++) {
                PartyWaypointData waypoint = PartyWaypointData.fromNBT(list.getCompoundTagAt(i));
                if (waypoint == null) continue;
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
        dirty = false;
        if (!saveAllInternal()) dirty = true;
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
