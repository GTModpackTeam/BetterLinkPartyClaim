package com.github.gtexpert.blpc.common.command.admin;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

import com.github.gtexpert.blpc.common.command.BLPCCommandHelper;

class CommandNameParsingTest {

    @Test
    void renameNeedsAnUnambiguousBoundary() {
        assertArrayEquals(new String[] { "Alpha", "Beta" }, RenameCommand.parseNames("Alpha Beta"));
        assertArrayEquals(new String[] { "Alpha", "Red Team" }, RenameCommand.parseNames("Alpha \"Red Team\""));
        assertArrayEquals(new String[] { "Red Team", "Blue" }, RenameCommand.parseNames("\"Red Team\" Blue"));
        assertNull(RenameCommand.parseNames("Alpha Red Team"));
        assertNull(RenameCommand.parseNames("Alpha"));
    }

    @Test
    void renameCompletionWorksWithOrWithoutTheQuote() {
        var names = Arrays.asList("Red Team", "Blue");
        var quoted = Arrays.asList("\"Red Team\"");
        assertEquals(quoted, RenameCommand.completeName("red", names));
        assertEquals(quoted, RenameCommand.completeName("\"Red", names));
        assertEquals(Arrays.asList("Blue"), RenameCommand.completeName("B", names));
    }

    @Test
    void completionOffersTheNextWordOfAName() {
        var names = Arrays.asList("Red Team", "Redstone", "Blue");
        assertEquals(Arrays.asList("Red", "Redstone"),
                BLPCCommandHelper.nextNameWords(new String[] { "red" }, names));
        assertEquals(Arrays.asList("Team"), BLPCCommandHelper.nextNameWords(new String[] { "Red", "" }, names));
    }
}
