package com.github.gtexpert.blpc.common.party;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fml.common.eventhandler.Event;

import org.junit.jupiter.api.Test;

import com.github.gtexpert.blpc.api.event.PartyEvent;
import com.github.gtexpert.blpc.api.party.Party;
import com.github.gtexpert.blpc.api.party.PartyRole;
import com.github.gtexpert.blpc.common.party.DefaultPartyProvider.DisbandMode;

public class DefaultPartyProviderTest {

    @Test
    void adminAddAndTransferPreserveMembershipIndex() {
        PartyManagerData data = PartyManagerData.getInstance();
        UUID owner = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        Party party = data.createParty("Admin test", owner);
        DefaultPartyProvider provider = new DefaultPartyProvider();
        try {
            assertTrue(provider.addMemberByAdmin(party, member));
            assertSame(party, data.getPartyByPlayer(member));
            assertFalse(provider.addMemberByAdmin(party, member));
            assertFalse(provider.transferOwnership(party, UUID.randomUUID()));
            assertTrue(provider.transferOwnership(party, member));
            assertEquals(member, party.getOwner());
            assertEquals(PartyRole.ADMIN, party.getRole(owner));
            data.removeMember(party.getPartyId(), owner);
            assertTrue(provider.addMemberByAdmin(party, owner));
        } finally {
            data.removeParty(party.getPartyId());
        }
    }

    @Test
    void vetoLeavesPartyIntactAndSuccessPostsOnce() {
        PartyManagerData data = PartyManagerData.getInstance();
        Party party = data.createParty("Disband test", UUID.randomUUID());
        var nativeRemovals = new AtomicInteger();
        var events = new ArrayList<Event>();
        Predicate<Event> veto = event -> {
            events.add(event);
            return event instanceof PartyEvent.Pre.Disbanded;
        };
        try {
            assertFalse(DefaultPartyProvider.finishDisband(party, null, DisbandMode.SELF,
                    () -> nativeRemovals.incrementAndGet() == 1, veto));
            assertSame(party, data.getParty(party.getPartyId()));
            assertEquals(0, nativeRemovals.get());
            assertEquals(1, events.size());
            assertTrue(events.get(0) instanceof PartyEvent.Pre.Disbanded);

            events.clear();
            assertTrue(DefaultPartyProvider.finishDisband(party, null, DisbandMode.SELF,
                    () -> nativeRemovals.incrementAndGet() == 1, event -> {
                        events.add(event);
                        return false;
                    }));
            assertNull(data.getParty(party.getPartyId()));
            assertEquals(1, nativeRemovals.get());
            assertEquals(2, events.size());
            assertTrue(events.get(0) instanceof PartyEvent.Pre.Disbanded);
            assertTrue(events.get(1) instanceof PartyEvent.Post.Disbanded);
        } finally {
            data.removeParty(party.getPartyId());
        }
    }

    @Test
    void linkedDisbandOnlyRemovesBackingMembershipAfterNativeSuccess() {
        PartyManagerData data = PartyManagerData.getInstance();
        UUID owner = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID remaining = UUID.randomUUID();
        Party full = data.createParty("Entirely linked", owner);
        Party mixed = data.createParty("Partly linked", member);
        data.addMember(mixed.getPartyId(), remaining, PartyRole.ADMIN);
        mixed.addInvite(owner, Long.MAX_VALUE);
        data.setBQuLinked(owner, true);
        data.setBQuLinked(member, true);
        Party nativeParty = new Party(Party.uuidFromIntId(42), "Linked BQ", 0);
        nativeParty.addMember(owner, PartyRole.OWNER);
        nativeParty.addMember(member, PartyRole.MEMBER);
        var posts = new AtomicInteger();
        try {
            assertFalse(DefaultPartyProvider.finishDisband(nativeParty, null, DisbandMode.NATIVE_LINKED,
                    () -> {
                        throw new AssertionError("Veto must prevent native removal");
                    }, event -> {
                        assertEquals(Collections.singletonList(full.getPartyId()),
                                ((PartyEvent.Pre.Disbanded) event).getBackingPartyIds());
                        return true;
                    }));
            assertFalse(DefaultPartyProvider.finishDisband(nativeParty, null, DisbandMode.NATIVE_LINKED,
                    () -> false, event -> {
                        assertTrue(event instanceof PartyEvent.Pre.Disbanded);
                        return false;
                    }));
            assertSame(full, data.getPartyByPlayer(owner));
            assertSame(mixed, data.getPartyByPlayer(member));
            assertTrue(data.isBQuLinked(owner));
            assertTrue(data.isBQuLinked(member));
            assertTrue(mixed.hasInvite(owner));

            assertTrue(DefaultPartyProvider.finishDisband(nativeParty, null, DisbandMode.NATIVE_LINKED,
                    () -> true, event -> {
                        if (event instanceof PartyEvent.Post.Disbanded post) {
                            posts.incrementAndGet();
                            assertEquals(nativeParty.getPartyId(), post.getPartyId());
                            assertEquals(Collections.singletonList(full.getPartyId()), post.getBackingPartyIds());
                            assertNull(data.getParty(full.getPartyId()));
                            assertNull(data.getPartyByPlayer(owner));
                            assertNull(data.getPartyByPlayer(member));
                            assertFalse(data.isBQuLinked(owner));
                            assertFalse(data.isBQuLinked(member));
                        }
                        return false;
                    }));
            assertEquals(1, posts.get());
            PartyManagerData reloadedData = new PartyManagerData();
            NBTTagCompound config = new NBTTagCompound();
            data.writeConfigNBT(config);
            reloadedData.readConfigNBT(config);
            for (Party stored : data.getAllParties()) reloadedData.addParty(Party.fromNBT(stored.toNBT()));
            assertNull(reloadedData.getParty(full.getPartyId()));
            assertNull(reloadedData.getPartyByPlayer(owner));
            assertNull(reloadedData.getPartyByPlayer(member));
            assertFalse(reloadedData.isBQuLinked(owner));
            assertFalse(reloadedData.isBQuLinked(member));
            Party reloaded = reloadedData.getPartyByPlayer(remaining);
            assertEquals(Collections.singletonList(remaining), reloaded.getMemberUUIDs());
            assertEquals(remaining, reloaded.getOwner());
            assertFalse(reloaded.hasInvite(owner));
            assertSame(mixed, data.getPartyByPlayer(remaining));
        } finally {
            data.removeParty(full.getPartyId());
            data.removeParty(mixed.getPartyId());
            data.setBQuLinked(owner, false);
            data.setBQuLinked(member, false);
        }
    }
}
