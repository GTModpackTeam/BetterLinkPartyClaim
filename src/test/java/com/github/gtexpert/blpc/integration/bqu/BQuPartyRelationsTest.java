package com.github.gtexpert.blpc.integration.bqu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.github.gtexpert.blpc.api.party.Party;
import com.github.gtexpert.blpc.api.party.PartyRole;
import com.github.gtexpert.blpc.api.party.RelationType;
import com.github.gtexpert.blpc.common.party.PartyManagerData;

class BQuPartyRelationsTest {

    @Test
    void oldRelationsStillResolveForLinkedPartiesAndAppearInSync() {
        PartyManagerData data = new PartyManagerData();
        UUID owner = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        Party backing = data.createParty("Owner's party", owner);
        Party memberBacking = data.createParty("Member's party", member);
        UUID linkedId = Party.uuidFromIntId(42);
        Party linked = new Party(linkedId, "Linked party", 0);
        linked.addMember(member, PartyRole.MEMBER);
        linked.addMember(owner, PartyRole.OWNER);
        assertSame(backing, BQuPartyProvider.findBackingParty(linked, data));

        UUID oldId = backing.getPartyId();
        Map<UUID, List<UUID>> linkedIds = Collections.singletonMap(oldId, Collections.singletonList(linkedId));
        Party original = data.createParty("Claim owner", UUID.randomUUID());
        for (RelationType relation : Arrays.asList(RelationType.ALLY, RelationType.ENEMY)) {
            if (relation == RelationType.ALLY) original.addAlly(oldId);
            else original.addEnemy(oldId);
            Party snapshot = Party.fromNBT(original.toNBT());
            assertEquals(relation, snapshot.getRelation(linkedId, oldId));
            assertEquals(RelationType.NONE, snapshot.getRelation(linkedId, memberBacking.getPartyId()));

            BQuPartyProvider.projectRelations(snapshot, linkedIds);
            assertEquals(relation, snapshot.getRelation(linkedId, linkedId));
            assertFalse(original.isAlly(linkedId));
            assertFalse(original.isEnemy(linkedId));
        }

        original.addAlly(linkedId);
        BQuPartyProvider.projectRelations(original, linkedIds);
        assertTrue(original.isAlly(linkedId));
        assertTrue(original.isEnemy(oldId));
    }
}
