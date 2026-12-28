package com.github.gtexpert.blpc.common.party;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class ServerPartyIdTest {

    @Test
    void removingTheServerPartyClearsTheSelection() {
        PartyManagerData.reset();
        PartyManagerData data = PartyManagerData.getInstance();
        var server = data.createParty("Server", UUID.randomUUID());
        var other = data.createParty("Other", UUID.randomUUID());
        data.setServerPartyId(server.getPartyId());

        data.removeParty(other.getPartyId());
        assertEquals(server.getPartyId(), data.getServerPartyId());

        data.removeParty(server.getPartyId());
        assertNull(data.getServerPartyId());
    }
}
