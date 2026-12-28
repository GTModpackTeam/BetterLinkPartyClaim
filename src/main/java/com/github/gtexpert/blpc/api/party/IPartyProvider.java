package com.github.gtexpert.blpc.api.party;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

import javax.annotation.Nullable;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;

/**
 * Service Provider Interface for party management.
 * <p>
 * All mutation methods identify the player's party by their UUID.
 * Two implementations exist: {@code DefaultPartyProvider} (self-managed)
 * and {@code BQuPartyProvider} (delegates to BetterQuesting).
 */
public interface IPartyProvider {

    // --- Query ---

    boolean areInSameParty(UUID playerA, UUID playerB);

    /** Returns the party name, or {@code null} if the player has no party. */
    @Nullable
    String getPartyName(UUID playerUUID);

    /**
     * Name of the party whose BLPC protection applies to the player. Override when
     * {@link #getPartyName} can name a party that {@link #getEffectiveParty} ignores.
     */
    @Nullable
    default String getEffectivePartyName(UUID playerUUID) {
        return getPartyName(playerUUID);
    }

    List<UUID> getPartyMembers(UUID playerUUID);

    /** Returns the role name, or {@code null} if not in a party. */
    @Nullable
    String getRole(UUID playerUUID);

    /**
     * Returns a stable storage-key identifier for the player's party, or {@code null}.
     * Unlike the display-facing {@link Party} objects synced to clients, this id is
     * guaranteed identical for every member of the same real party.
     */
    @Nullable
    default UUID getPartyId(UUID playerUUID) {
        return null;
    }

    /**
     * Returns the fully-populated {@link Party} for authoritative server-side checks.
     * Unlike reading a local {@code PartyManagerData} record directly, this reflects
     * live membership even for members who joined through a delegate's own UI (e.g.
     * BQu's native party screen). Returns {@code null} if the player has no party.
     */
    @Nullable
    default Party getEffectiveParty(UUID playerUUID) {
        return null;
    }

    /** UUID used by older saves for relations targeting this party. */
    default UUID getLegacyRelationId(Party party) {
        return party.getPartyId();
    }

    /** Resolves the old saved relation ID when the caller only has a target party ID. */
    default UUID getLegacyRelationId(UUID partyId) {
        return partyId;
    }

    /** Backing record for settings changes after the caller checks the effective role. */
    @Nullable
    default Party getSettingsParty(Party party) {
        return party;
    }

    @Nullable
    default Party getOrCreateSettingsParty(Party party) {
        return getSettingsParty(party);
    }

    /** Convenience shortcut for {@code getEffectiveParty(uuid).getOwner()}. */
    @Nullable
    default UUID getOwner(UUID playerUUID) {
        Party party = getEffectiveParty(playerUUID);
        return party != null ? party.getOwner() : null;
    }

    /** Returns the party with the given name, or {@code null}. */
    @Nullable
    default Party findByName(String name) {
        return null;
    }

    @Nullable
    default Party findById(UUID partyId) {
        return null;
    }

    default List<String> allPartyNames() {
        return Collections.emptyList();
    }

    /** Returns all known {@link Party} objects. Default: empty. */
    default List<Party> getAllParties() {
        return Collections.emptyList();
    }

    default List<Party> pendingInvitesFor(UUID playerUUID) {
        return Collections.emptyList();
    }

    // --- Mutation ---

    /** Returns false if the player already has a party. */
    boolean createParty(EntityPlayerMP player, String name);

    /** Returns false on a veto without changing the party. */
    /** Applies the disband veto before mutation; on success the provider persists and syncs the change. */
    boolean disbandParty(EntityPlayerMP player);

    /** Disbands a party for an already authorized administrative caller. */
    default boolean disbandByAdmin(Party party, World world) {
        return false;
    }

    boolean renameParty(EntityPlayerMP player, String newName);

    default boolean renameByAdmin(Party party, String newName) {
        return false;
    }

    boolean invitePlayer(EntityPlayerMP inviter, String targetUsername);

    boolean acceptInvite(EntityPlayerMP player, UUID partyId);

    /** Returns false if the actor is the owner trying to leave. */
    boolean kickOrLeave(EntityPlayerMP actor, String targetUsername);

    boolean changeRole(EntityPlayerMP actor, String targetUsername, String newRole);

    /** Changes ownership for an already authorized caller. */
    default boolean transferOwnership(Party party, UUID targetId) {
        return false;
    }

    /** Adds a member for an already authorized administrative caller. */
    default boolean addMemberByAdmin(Party party, UUID targetId) {
        return false;
    }

    default boolean kickMemberByAdmin(Party party, UUID targetId) {
        return false;
    }

    default boolean declineInvite(Party party, UUID playerId) {
        if (!party.hasInvite(playerId)) return false;
        party.removeInvite(playerId);
        return true;
    }

    default boolean hasNativeParty(UUID playerUUID) {
        return getPartyName(playerUUID) != null;
    }

    /**
     * Returns true if the player is in a BQu-linked party, so mutations should
     * route through this provider instead of the self-managed fallback.
     */
    default boolean isLinkedParty(UUID playerUUID) {
        return false;
    }

    /**
     * Ensures a native party exists for the owner with the same members as the
     * given BLPC party. Returns {@code true} if the native party is ready for linking.
     */
    default boolean ensureNativePartyWithMembers(EntityPlayerMP owner,
                                                 Party blpcParty) {
        return hasNativeParty(owner.getUniqueID());
    }

    void syncToAll();

    default void syncToPlayer(EntityPlayerMP player) {}

    default long countClaims(UUID partyId) {
        return 0;
    }

    NBTTagCompound serializeForClient();
}
