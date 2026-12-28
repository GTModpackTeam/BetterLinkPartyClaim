package com.github.gtexpert.blpc.integration.bqu;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.FMLCommonHandler;

import com.github.gtexpert.blpc.api.party.IPartyProvider;
import com.github.gtexpert.blpc.api.party.Party;
import com.github.gtexpert.blpc.api.party.PartyProviderRegistry;
import com.github.gtexpert.blpc.api.party.PartyRole;
import com.github.gtexpert.blpc.api.party.RelationType;
import com.github.gtexpert.blpc.common.ModLog;
import com.github.gtexpert.blpc.common.chunk.ChunkManagerData;
import com.github.gtexpert.blpc.common.network.ModNetwork;
import com.github.gtexpert.blpc.common.network.message.PartySync;
import com.github.gtexpert.blpc.common.party.DefaultPartyProvider;
import com.github.gtexpert.blpc.common.party.DefaultPartyProvider.DisbandMode;
import com.github.gtexpert.blpc.common.party.PartyManagerData;

import betterquesting.api.api.ApiReference;
import betterquesting.api.api.QuestingAPI;
import betterquesting.api.enums.EnumPartyStatus;
import betterquesting.api.network.QuestingPacket;
import betterquesting.api.properties.NativeProps;
import betterquesting.api.questing.party.IParty;
import betterquesting.api.questing.party.IPartyDatabase;
import betterquesting.api2.storage.DBEntry;
import betterquesting.network.PacketSender;
import betterquesting.network.handlers.NetPartySync;
import betterquesting.questing.party.PartyInvitations;
import betterquesting.questing.party.PartyManager;

/**
 * BetterQuesting party provider. Delegates to BQu's {@code PartyManager} API.
 * <p>
 * All query methods follow a fallback chain: BQu first, then self-managed ({@link DefaultPartyProvider}).
 * Mutation methods operate on BQu when the player has a BQu party, otherwise fall back to self-managed.
 * Mutations also mirror to self-managed data to preserve chunk claim associations if BQu party is later deleted.
 */
public class BQuPartyProvider implements IPartyProvider {

    private final DefaultPartyProvider fallback = new DefaultPartyProvider();

    @Override
    public boolean areInSameParty(UUID playerA, UUID playerB) {
        try {
            IPartyDatabase partyDb = QuestingAPI.getAPI(ApiReference.PARTY_DB);
            for (DBEntry<IParty> entry : partyDb.getEntries()) {
                IParty party = entry.getValue();
                if (party == null) continue;
                if (party.getStatus(playerA) != null && party.getStatus(playerB) != null) {
                    return true;
                }
            }
        } catch (Exception e) {
            ModLog.BQU.debug("BQu party DB lookup failed in areInSameParty", e);
        }
        return fallback.areInSameParty(playerA, playerB);
    }

    @Override
    @Nullable
    public String getPartyName(UUID playerUUID) {
        DBEntry<IParty> entry = PartyManager.INSTANCE.getParty(playerUUID);
        if (entry != null) return entry.getValue().getProperties().getProperty(NativeProps.NAME);
        return fallback.getPartyName(playerUUID);
    }

    @Override
    @Nullable
    public String getEffectivePartyName(UUID playerUUID) {
        Party party = getEffectiveParty(playerUUID);
        return party != null ? party.getName() : null;
    }

    @Override
    public List<UUID> getPartyMembers(UUID playerUUID) {
        DBEntry<IParty> entry = PartyManager.INSTANCE.getParty(playerUUID);
        if (entry != null) return new ArrayList<>(entry.getValue().getMembers());
        return fallback.getPartyMembers(playerUUID);
    }

    @Override
    @Nullable
    public String getRole(UUID playerUUID) {
        DBEntry<IParty> entry = PartyManager.INSTANCE.getParty(playerUUID);
        if (entry != null) {
            EnumPartyStatus status = entry.getValue().getStatus(playerUUID);
            return status != null ? status.name() : null;
        }
        return fallback.getRole(playerUUID);
    }

    /**
     * Derived from BQu's own integer party ID, independent of its owner and BLPC records.
     */
    @Override
    @Nullable
    public UUID getPartyId(UUID playerUUID) {
        DBEntry<IParty> entry = PartyManager.INSTANCE.getParty(playerUUID);
        if (entry != null) return Party.uuidFromIntId(entry.getID());
        return fallback.getPartyId(playerUUID);
    }

    /**
     * Looks up the player's BQu party directly (O(1) via BQu's own player index) rather than
     * scanning every party like {@link #serializeForClient}, since this is called from hot
     * per-action checks (block break/interact, claim limits, chunk transit).
     */
    @Override
    @Nullable
    public Party getEffectiveParty(UUID playerUUID) {
        DBEntry<IParty> entry = PartyManager.INSTANCE.getParty(playerUUID);
        if (entry != null && isLinked(entry)) return buildMergedParty(entry);
        Party self = fallback.getEffectiveParty(playerUUID);
        return self == null ? null : withoutLinkedMembers(self);
    }

    /** The self-managed record minus members who now belong to a linked BQu party. */
    private Party withoutLinkedMembers(Party self) {
        if (self.getMemberUUIDs().stream().noneMatch(this::isLinkedParty)) return self;
        Party effective = new Party(self.getPartyId(), self.getName(), self.getCreatedAt());
        effective.copySettingsFrom(self);
        self.getMembers().forEach((member, role) -> {
            if (!isLinkedParty(member)) effective.addMember(member, role);
        });
        return effective;
    }

    @Override
    public boolean hasNativeParty(UUID playerUUID) {
        return PartyManager.INSTANCE.getParty(playerUUID) != null;
    }

    @Override
    @Nullable
    public Party findByName(String name) {
        for (DBEntry<IParty> entry : PartyManager.INSTANCE.getEntries()) {
            if (!isLinked(entry)) continue;
            Party party = buildMergedParty(entry);
            if (party.getName().equalsIgnoreCase(name)) return party;
        }
        return fallback.findByName(name);
    }

    @Override
    public List<String> allPartyNames() {
        List<String> names = new ArrayList<>(fallback.allPartyNames());
        for (DBEntry<IParty> entry : PartyManager.INSTANCE.getEntries()) {
            if (!isLinked(entry)) continue;
            String name = buildMergedParty(entry).getName();
            if (!names.contains(name)) names.add(name);
        }
        return names;
    }

    @Override
    public List<Party> getAllParties() {
        List<Party> parties = new ArrayList<>();
        for (Party self : fallback.getAllParties()) {
            Party rest = withoutLinkedMembers(self);
            // An empty record that lost nobody (e.g. an ownerless server party) stays listed.
            if (rest == self || !rest.getMembers().isEmpty()) parties.add(rest);
        }
        for (DBEntry<IParty> entry : PartyManager.INSTANCE.getEntries()) {
            if (isLinked(entry)) parties.add(buildMergedParty(entry));
        }
        return parties;
    }

    @Override
    public List<Party> pendingInvitesFor(UUID playerUUID) {
        List<Party> parties = new ArrayList<>(fallback.pendingInvitesFor(playerUUID));
        for (Map.Entry<Integer, Long> invite : PartyInvitations.INSTANCE.getPartyInvites(playerUUID)) {
            if (invite.getValue() <= System.currentTimeMillis()) continue;
            Party party = findById(Party.uuidFromIntId(invite.getKey()));
            if (party != null) {
                party.addInvite(playerUUID, invite.getValue());
                parties.add(party);
            }
        }
        return parties;
    }

    /**
     * Checks the player's <em>current</em> BQu party membership for any linked member, rather
     * than a per-player flag — a member who joined this same BQu party after the owner's link
     * action (typically through BQu's own party screen) is recognized without requiring the flag
     * to be separately propagated to them.
     */
    @Override
    public boolean isLinkedParty(UUID playerUUID) {
        DBEntry<IParty> entry = PartyManager.INSTANCE.getParty(playerUUID);
        return entry != null && isLinked(entry);
    }

    private static boolean isLinked(DBEntry<IParty> entry) {
        PartyManagerData pmData = PartyManagerData.getInstance();
        for (UUID memberId : entry.getValue().getMembers()) {
            if (pmData.isBQuLinked(memberId)) return true;
        }
        return false;
    }

    @Override
    public boolean ensureNativePartyWithMembers(EntityPlayerMP owner, Party blpcParty) {
        UUID ownerId = QuestingAPI.getQuestingUUID(owner);
        DBEntry<IParty> entry = PartyManager.INSTANCE.getParty(ownerId);

        if (entry == null) {
            int partyId = PartyManager.INSTANCE.nextID();
            IParty bqParty = PartyManager.INSTANCE.createNew(partyId);
            bqParty.getProperties().setProperty(NativeProps.NAME, blpcParty.getName());
            bqParty.setStatus(ownerId, EnumPartyStatus.OWNER);
            for (Map.Entry<UUID, PartyRole> member : blpcParty.getMembers().entrySet()) {
                if (member.getKey().equals(ownerId)) continue;
                bqParty.setStatus(member.getKey(), mapToBQuRole(member.getValue()));
            }
            NetPartySync.sendSync(null, new int[] { partyId });
            return true;
        }

        IParty bqParty = entry.getValue();
        for (Map.Entry<UUID, PartyRole> member : blpcParty.getMembers().entrySet()) {
            UUID memberId = member.getKey();
            if (bqParty.getStatus(memberId) == null) {
                bqParty.setStatus(memberId, mapToBQuRole(member.getValue()));
            }
        }
        NetPartySync.quickSync(entry.getID());
        return true;
    }

    @Override
    public boolean createParty(EntityPlayerMP player, String name) {
        UUID playerId = QuestingAPI.getQuestingUUID(player);
        if (PartyManager.INSTANCE.getParty(playerId) != null) return false;

        int partyId = PartyManager.INSTANCE.nextID();
        IParty party = PartyManager.INSTANCE.createNew(partyId);
        party.getProperties().setProperty(NativeProps.NAME, name);
        party.setStatus(playerId, EnumPartyStatus.OWNER);
        NetPartySync.sendSync(new EntityPlayerMP[] { player }, new int[] { partyId });
        fallback.createParty(player, name);
        return true;
    }

    @Override
    public boolean disbandParty(EntityPlayerMP player) {
        UUID playerId = QuestingAPI.getQuestingUUID(player);
        DBEntry<IParty> entry = PartyManager.INSTANCE.getParty(playerId);

        if (entry == null || !isLinked(entry)) {
            return fallback.disbandParty(player);
        }

        IParty party = entry.getValue();
        EnumPartyStatus status = party.getStatus(playerId);
        if (status != EnumPartyStatus.OWNER && !player.canUseCommand(2, "")) return false;

        return disbandNative(entry.getID(), player.world);
    }

    @Override
    public boolean disbandByAdmin(Party party, World world) {
        for (DBEntry<IParty> entry : PartyManager.INSTANCE.getEntries()) {
            if (Party.uuidFromIntId(entry.getID()).equals(party.getPartyId()))
                return disbandNative(entry.getID(), world);
        }
        return fallback.disbandByAdmin(party, world);
    }

    public static boolean disbandNative(int id, World world) {
        for (DBEntry<IParty> entry : PartyManager.INSTANCE.getEntries()) {
            if (entry.getID() != id) continue;
            Party merged = new BQuPartyProvider().buildMergedParty(entry);
            DisbandMode mode = isLinked(entry) ? DisbandMode.NATIVE_LINKED : DisbandMode.NATIVE_UNLINKED;
            boolean removed = DefaultPartyProvider.finishDisband(merged, world, mode, () -> {
                if (!PartyManager.INSTANCE.removeID(id)) return false;
                PartyInvitations.INSTANCE.purgeInvites(id);
                return true;
            });
            if (removed) {
                NBTTagCompound action = new NBTTagCompound();
                action.setInteger("action", 1);
                action.setInteger("partyID", id);
                PacketSender.INSTANCE
                        .sendToAll(new QuestingPacket(new ResourceLocation("betterquesting", "party_action"), action));
                PartyProviderRegistry.get().syncToAll();
            }
            return removed;
        }
        return false;
    }

    @Override
    public boolean renameParty(EntityPlayerMP player, String newName) {
        UUID playerId = QuestingAPI.getQuestingUUID(player);
        DBEntry<IParty> entry = PartyManager.INSTANCE.getParty(playerId);

        if (entry == null) return fallback.renameParty(player, newName);

        EnumPartyStatus status = entry.getValue().getStatus(playerId);
        PartyRole role = BQuPartyProvider.mapRole(status);
        if (!role.canEditName() && !player.canUseCommand(2, "")) return false;

        entry.getValue().getProperties().setProperty(NativeProps.NAME, newName);
        NetPartySync.quickSync(entry.getID());
        return true;
    }

    @Override
    public boolean renameByAdmin(Party party, String newName) {
        int id = findBQuIntId(party.getPartyId());
        if (id < 0) return fallback.renameByAdmin(party, newName);
        for (DBEntry<IParty> entry : PartyManager.INSTANCE.getEntries()) {
            if (entry.getID() != id || !isLinked(entry)) continue;
            entry.getValue().getProperties().setProperty(NativeProps.NAME, newName);
            NetPartySync.quickSync(id);
            return true;
        }
        return false;
    }

    @Override
    public boolean invitePlayer(EntityPlayerMP inviter, String targetUsername) {
        UUID inviterId = QuestingAPI.getQuestingUUID(inviter);
        DBEntry<IParty> entry = PartyManager.INSTANCE.getParty(inviterId);

        if (entry == null) return fallback.invitePlayer(inviter, targetUsername);

        EnumPartyStatus status = entry.getValue().getStatus(inviterId);
        if (status == null || status.ordinal() < EnumPartyStatus.ADMIN.ordinal()) {
            if (!inviter.canUseCommand(2, "")) return false;
        }

        MinecraftServer server = inviter.getServer();
        if (server == null) return false;
        EntityPlayerMP target = server.getPlayerList().getPlayerByUsername(targetUsername);
        if (target == null) return false;
        UUID targetId = QuestingAPI.getQuestingUUID(target);
        if (entry.getValue().getStatus(targetId) != null) return false;
        if (PartyManager.INSTANCE.getParty(targetId) != null) return false;
        Party backing = PartyManagerData.getInstance().getPartyByPlayer(targetId);
        if (backing != null && backing != findBackingParty(buildMergedParty(entry), PartyManagerData.getInstance()))
            return false;

        PartyInvitations.INSTANCE.postInvite(targetId, entry.getID(), 300000L);
        NetPartySync.sendSync(new EntityPlayerMP[] { target }, new int[] { entry.getID() });
        return true;
    }

    @Override
    public boolean acceptInvite(EntityPlayerMP player, UUID partyId) {
        UUID playerId = QuestingAPI.getQuestingUUID(player);
        int bquId = findBQuIntId(partyId);
        if (bquId < 0) return fallback.acceptInvite(player, partyId);
        if (PartyManager.INSTANCE.getParty(playerId) != null) return false;
        IParty party = PartyManager.INSTANCE.getValue(bquId);
        if (party == null) return fallback.acceptInvite(player, partyId);

        Party backing = PartyManagerData.getInstance().getPartyByPlayer(playerId);
        Party target = findById(partyId);
        if (target == null || (backing != null && backing != findBackingParty(target, PartyManagerData.getInstance())))
            return false;
        Party targetBacking = findBackingParty(target, PartyManagerData.getInstance());

        if (PartyInvitations.INSTANCE.getPartyInvites(playerId).stream()
                .noneMatch(invite -> invite.getKey() == bquId))
            return false;
        boolean accepted = PartyInvitations.INSTANCE.acceptInvite(playerId, bquId);
        if (accepted) {
            if (backing == null && targetBacking != null) {
                PartyManagerData.getInstance().addMember(targetBacking.getPartyId(), playerId, PartyRole.MEMBER);
            }
            PartyManagerData.getInstance().setBQuLinked(playerId, true);
            NetPartySync.quickSync(bquId);
        }
        return accepted;
    }

    private int findBQuIntId(UUID partyId) {
        for (DBEntry<IParty> entry : PartyManager.INSTANCE.getEntries()) {
            if (Party.uuidFromIntId(entry.getID()).equals(partyId)) {
                return entry.getID();
            }
        }
        return -1;
    }

    @Override
    public boolean kickOrLeave(EntityPlayerMP actor, String targetUsername) {
        UUID actorId = QuestingAPI.getQuestingUUID(actor);
        DBEntry<IParty> entry = PartyManager.INSTANCE.getParty(actorId);

        if (entry == null) return fallback.kickOrLeave(actor, targetUsername);

        MinecraftServer server = actor.getServer();
        if (server == null) return false;

        IParty party = entry.getValue();
        Party backing = findBackingParty(buildMergedParty(entry), PartyManagerData.getInstance());
        UUID removedId;
        if (targetUsername.equals(actor.getName())) {
            if (party.getStatus(actorId) == EnumPartyStatus.OWNER) return false;
            if (party.getMembers().size() == 1) return disbandNative(entry.getID(), actor.world);
            party.kickUser(actorId);
            removedId = actorId;
        } else {
            UUID targetId = findMemberId(server, entry, targetUsername);
            if (targetId == null) return false;

            EnumPartyStatus actorStatus = party.getStatus(actorId);
            EnumPartyStatus targetStatus = party.getStatus(targetId);
            if (actorStatus == null || targetStatus == null) return false;
            if (!actor.canUseCommand(2, "") && actorStatus.ordinal() <= targetStatus.ordinal()) return false;

            party.kickUser(targetId);
            removedId = targetId;
        }

        PartyManagerData data = PartyManagerData.getInstance();
        if (backing != null && data.getPartyByPlayer(removedId) == backing) {
            data.removeMember(backing.getPartyId(), removedId);
        }

        NetPartySync.quickSync(entry.getID());
        return true;
    }

    /** Resolves a typed name to a member, online or not. */
    @Nullable
    private UUID findMemberId(MinecraftServer server, DBEntry<IParty> entry, String name) {
        EntityPlayerMP online = server.getPlayerList().getPlayerByUsername(name);
        return online != null ? QuestingAPI.getQuestingUUID(online) :
                buildMergedParty(entry).findMemberByUsername(server, name);
    }

    @Override
    public Party findById(UUID partyId) {
        for (DBEntry<IParty> entry : PartyManager.INSTANCE.getEntries()) {
            if (!isLinked(entry)) continue;
            Party merged = buildMergedParty(entry);
            if (merged.getPartyId().equals(partyId)) return merged;
            Party backing = findBackingParty(merged, PartyManagerData.getInstance());
            if (backing != null && backing.getPartyId().equals(partyId) && movedTo(backing, merged) && aliases(backing))
                return merged;
        }
        return fallback.findById(partyId);
    }

    /** A record still listed with its own members keeps its id, except for the selected server party. */
    private boolean aliases(Party backing) {
        return backing.getPartyId().equals(PartyManagerData.getInstance().getServerPartyId()) ||
                withoutLinkedMembers(backing).getMembers().isEmpty();
    }

    /** A single shared member is not enough: the backing record's owner (or everyone) must have moved. */
    private static boolean movedTo(Party backing, Party linked) {
        UUID owner = backing.getOwner();
        return owner != null ? linked.isMember(owner) :
                linked.getMemberUUIDs().containsAll(backing.getMemberUUIDs());
    }

    @Override
    public boolean transferOwnership(Party party, UUID targetId) {
        int id = findBQuIntId(party.getPartyId());
        DBEntry<IParty> entry = id < 0 ? null : PartyManager.INSTANCE.getParty(targetId);
        if (entry == null || entry.getID() != id || !isLinked(entry)) {
            return fallback.transferOwnership(party, targetId);
        }
        IParty nativeParty = entry.getValue();
        if (nativeParty.getStatus(targetId) == null) return false;
        UUID oldOwner = party.getOwner();
        PartyManagerData data = PartyManagerData.getInstance();
        Party backing = findBackingParty(party, data);
        Party targetBacking = data.getPartyByPlayer(targetId);
        if (targetBacking != null && targetBacking != backing) return false;
        if (oldOwner != null && !oldOwner.equals(targetId)) nativeParty.setStatus(oldOwner, EnumPartyStatus.ADMIN);
        nativeParty.setStatus(targetId, EnumPartyStatus.OWNER);
        if (nativeParty.getStatus(targetId) != EnumPartyStatus.OWNER) return false;
        if (backing != null) {
            if (!backing.isMember(targetId)) data.addMember(backing.getPartyId(), targetId, PartyRole.MEMBER);
            data.setRole(backing.getPartyId(), targetId, PartyRole.OWNER);
        }
        data.setBQuLinked(targetId, true);
        NetPartySync.quickSync(id);
        return true;
    }

    @Override
    public boolean addMemberByAdmin(Party party, UUID targetId) {
        int id = findBQuIntId(party.getPartyId());
        if (id < 0) return fallback.addMemberByAdmin(party, targetId);
        if (PartyManager.INSTANCE.getParty(targetId) != null) return false;
        for (DBEntry<IParty> entry : PartyManager.INSTANCE.getEntries()) {
            if (entry.getID() != id || !isLinked(entry)) continue;
            if (!party.canAddMember()) return false;
            PartyManagerData data = PartyManagerData.getInstance();
            Party backing = findBackingParty(party, data);
            Party targetBacking = data.getPartyByPlayer(targetId);
            if (targetBacking != null && targetBacking != backing) return false;
            entry.getValue().setStatus(targetId, EnumPartyStatus.MEMBER);
            if (entry.getValue().getStatus(targetId) == null) return false;
            if (backing != null && targetBacking == null)
                data.addMember(backing.getPartyId(), targetId, PartyRole.MEMBER);
            data.setBQuLinked(targetId, true);
            NetPartySync.quickSync(id);
            return true;
        }
        return false;
    }

    @Override
    public boolean kickMemberByAdmin(Party party, UUID targetId) {
        int id = findBQuIntId(party.getPartyId());
        if (id < 0) return fallback.kickMemberByAdmin(party, targetId);
        for (DBEntry<IParty> entry : PartyManager.INSTANCE.getEntries()) {
            if (entry.getID() != id || !isLinked(entry) ||
                    entry.getValue().getStatus(targetId) == null ||
                    entry.getValue().getStatus(targetId) == EnumPartyStatus.OWNER)
                continue;
            PartyManagerData data = PartyManagerData.getInstance();
            Party backing = findBackingParty(party, data);
            entry.getValue().kickUser(targetId);
            if (entry.getValue().getStatus(targetId) != null) return false;
            if (backing != null && data.getPartyByPlayer(targetId) == backing)
                data.removeMember(backing.getPartyId(), targetId);
            data.setBQuLinked(targetId, false);
            NetPartySync.quickSync(id);
            return true;
        }
        return false;
    }

    @Override
    public boolean declineInvite(Party party, UUID playerId) {
        int id = findBQuIntId(party.getPartyId());
        if (id < 0) return fallback.declineInvite(party, playerId);
        if (PartyInvitations.INSTANCE.getPartyInvites(playerId).stream()
                .noneMatch(invite -> invite.getKey() == id && invite.getValue() > System.currentTimeMillis()))
            return false;
        PartyInvitations.INSTANCE.revokeInvites(playerId, id);
        return true;
    }

    @Override
    public boolean changeRole(EntityPlayerMP actor, String targetUsername, String newRole) {
        UUID actorId = QuestingAPI.getQuestingUUID(actor);
        DBEntry<IParty> entry = PartyManager.INSTANCE.getParty(actorId);

        if (entry == null) return fallback.changeRole(actor, targetUsername, newRole);

        EnumPartyStatus actorStatus = entry.getValue().getStatus(actorId);
        if (actorStatus != EnumPartyStatus.OWNER && !actor.canUseCommand(2, "")) return false;

        MinecraftServer server = actor.getServer();
        if (server == null) return false;
        UUID targetId = findMemberId(server, entry, targetUsername);
        if (targetId == null || entry.getValue().getStatus(targetId) == null) return false;

        EnumPartyStatus role;
        try {
            role = EnumPartyStatus.valueOf(newRole);
        } catch (IllegalArgumentException e) {
            return false;
        }

        PartyManagerData data = PartyManagerData.getInstance();
        Party backing = isLinked(entry) ? findBackingParty(buildMergedParty(entry), data) : null;
        entry.getValue().setStatus(targetId, role);
        // Unlinking keeps the BLPC record, so it has to follow every role BQu changed (incl. the old owner).
        if (backing != null) {
            for (UUID member : entry.getValue().getMembers()) {
                if (data.getPartyByPlayer(member) == backing)
                    data.setRole(backing.getPartyId(), member, mapRole(entry.getValue().getStatus(member)));
            }
        }
        NetPartySync.quickSync(entry.getID());
        return true;
    }

    @Override
    public long countClaims(UUID partyId) {
        return ChunkManagerData.getInstance().countClaimsForParty(partyId);
    }

    @Override
    public void syncToAll() {
        NetPartySync.sendSync(null, null);
        syncBlpcParties();
    }

    public void syncBlpcParties() {
        autoUnlinkOrphanedPlayers();
        NBTTagCompound syncData = serializeForClient();
        ModNetwork.INSTANCE.sendToAll(new PartySync(syncData));
    }

    @Override
    public void syncToPlayer(EntityPlayerMP player) {
        ModNetwork.INSTANCE.sendTo(new PartySync(serializeForClient()), player);
    }

    /**
     * Merges one BQu party's live membership with settings/relations copied from whichever
     * member happens to have a BLPC-side {@link Party} record (preferring the BQu owner's, so
     * the owner's protection settings win if members disagree). Shared by
     * {@link #serializeForClient} (client display) and {@link #getEffectiveParty} (server-side
     * authoritative checks) so both stay in sync as this logic evolves.
     */
    private Party buildMergedParty(DBEntry<IParty> entry) {
        IParty bqParty = entry.getValue();
        UUID blpcPartyId = Party.uuidFromIntId(entry.getID());
        String bqName = bqParty.getProperties().getProperty(NativeProps.NAME);
        if (bqName == null) bqName = "Party " + blpcPartyId.toString().substring(0, 8);
        Party party = new Party(blpcPartyId, bqName, 0L);
        for (UUID memberId : bqParty.getMembers()) {
            party.addMember(memberId, mapRole(bqParty.getStatus(memberId)));
        }
        Party sourceSelfParty = findBackingParty(party, PartyManagerData.getInstance());
        if (sourceSelfParty != null) {
            party.copySettingsFrom(sourceSelfParty);
        }
        return party;
    }

    @Nullable
    static Party findBackingParty(Party party, PartyManagerData data) {
        Party stored = data.getParty(party.getPartyId());
        if (stored != null) return stored;
        Party first = null;
        Party owner = null;
        for (Map.Entry<UUID, PartyRole> member : party.getMembers().entrySet()) {
            Party backing = data.getPartyByPlayer(member.getKey());
            if (backing == null) continue;
            if (first == null) first = backing;
            if (member.getValue() == PartyRole.OWNER) owner = backing;
        }
        return owner != null ? owner : first;
    }

    @Override
    @Nullable
    public Party getSettingsParty(Party party) {
        return findBackingParty(party, PartyManagerData.getInstance());
    }

    @Override
    public Party getOrCreateSettingsParty(Party party) {
        return getOrCreateBackingParty(party, PartyManagerData.getInstance());
    }

    static Party getOrCreateBackingParty(Party party, PartyManagerData data) {
        Party backing = findBackingParty(party, data);
        if (backing != null) return backing;
        backing = new Party(party.getPartyId(), party.getName(), party.getCreatedAt());
        backing.copySettingsFrom(party);
        party.getMembers().forEach(backing::addMember);
        data.addParty(backing);
        return backing;
    }

    @Override
    public UUID getLegacyRelationId(Party party) {
        Party backing = getSettingsParty(party);
        return backing == null ? party.getPartyId() : backing.getPartyId();
    }

    @Override
    public UUID getLegacyRelationId(UUID partyId) {
        for (DBEntry<IParty> entry : PartyManager.INSTANCE.getEntries()) {
            if (partyId.equals(Party.uuidFromIntId(entry.getID())) && isLinked(entry)) {
                return getLegacyRelationId(buildMergedParty(entry));
            }
        }
        return partyId;
    }

    static void projectRelations(Party source, Map<UUID, List<UUID>> linkedIds) {
        Set<UUID> recordedIds = new HashSet<>(source.getAllies());
        recordedIds.addAll(source.getEnemies());
        for (UUID legacyId : recordedIds) {
            List<UUID> ids = linkedIds.get(legacyId);
            if (ids == null) continue;
            for (UUID id : ids) {
                RelationType relation = source.getRelation(id, legacyId);
                if (relation == RelationType.ALLY) source.addAlly(id);
                if (relation == RelationType.ENEMY) source.addEnemy(id);
            }
        }
    }

    @Override
    public NBTTagCompound serializeForClient() {
        NBTTagList list = new NBTTagList();
        Set<UUID> bquMembers = new HashSet<>();
        Map<UUID, Party> visibleParties = new LinkedHashMap<>();
        Map<UUID, List<UUID>> linkedIds = new HashMap<>();

        for (DBEntry<IParty> entry : PartyManager.INSTANCE.getEntries()) {
            IParty bqParty = entry.getValue();
            if (bqParty == null) continue;
            if (bqParty.getMembers().isEmpty()) continue;

            if (!isLinked(entry)) continue;

            Party party = buildMergedParty(entry);
            MinecraftServer server = FMLCommonHandler.instance()
                    .getMinecraftServerInstance();
            if (server != null) {
                for (EntityPlayerMP player : server.getPlayerList().getPlayers()) {
                    UUID playerId = QuestingAPI.getQuestingUUID(player);
                    for (Map.Entry<Integer, Long> invite : PartyInvitations.INSTANCE.getPartyInvites(playerId)) {
                        if (invite.getKey() == entry.getID()) party.addInvite(playerId, invite.getValue());
                    }
                }
            }
            bquMembers.addAll(bqParty.getMembers());
            visibleParties.put(party.getPartyId(), party);
            UUID legacyId = getLegacyRelationId(party);
            if (!legacyId.equals(party.getPartyId())) {
                linkedIds.computeIfAbsent(legacyId, id -> new ArrayList<>()).add(party.getPartyId());
            }
        }

        NBTTagCompound selfData = fallback.serializeForClient();
        NBTTagList selfList = selfData.getTagList("parties", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < selfList.tagCount(); i++) {
            Party selfParty = Party.fromNBT(selfList.getCompoundTagAt(i));
            for (UUID memberId : new ArrayList<>(selfParty.getMemberUUIDs())) {
                if (bquMembers.contains(memberId)) selfParty.removeMember(memberId);
            }
            if (!selfParty.getMemberUUIDs().isEmpty()) {
                visibleParties.put(selfParty.getPartyId(), selfParty);
            }
        }

        PartyManagerData data = PartyManagerData.getInstance();
        for (Party visible : visibleParties.values()) {
            projectRelations(visible, linkedIds);
            visible.resolvePlayerNames(id -> visibleParties.getOrDefault(id, data.getParty(id)));
            list.appendTag(visible.toSyncNBT());
        }

        NBTTagCompound root = new NBTTagCompound();
        root.setTag("parties", list);

        // Built from bquMembers (live BQu membership of every linked party), not the raw
        // bquLinkedPlayers flag set — a member who joined a linked party after the owner's
        // link action has no flag of their own but is still genuinely linked. Included even
        // when empty so the client clears stale bquLinked state.
        NBTTagList bquLinkedList = new NBTTagList();
        for (UUID memberId : bquMembers) {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setUniqueId("uuid", memberId);
            bquLinkedList.appendTag(tag);
        }
        root.setTag("bquLinked", bquLinkedList);

        return root;
    }

    private void autoUnlinkOrphanedPlayers() {
        PartyManagerData data = PartyManagerData.getInstance();
        for (UUID playerId : new ArrayList<>(data.getBQuLinkedPlayers())) {
            if (PartyManager.INSTANCE.getParty(playerId) == null) {
                data.setBQuLinked(playerId, false);
            }
        }
    }

    static EnumPartyStatus mapToBQuRole(PartyRole role) {
        return switch (role) {
            case OWNER -> EnumPartyStatus.OWNER;
            case ADMIN -> EnumPartyStatus.ADMIN;
            case MEMBER -> EnumPartyStatus.MEMBER;
        };
    }

    static PartyRole mapRole(EnumPartyStatus status) {
        if (status == null) return PartyRole.MEMBER;
        return switch (status) {
            case OWNER -> PartyRole.OWNER;
            case ADMIN -> PartyRole.ADMIN;
            default -> PartyRole.MEMBER;
        };
    }
}
