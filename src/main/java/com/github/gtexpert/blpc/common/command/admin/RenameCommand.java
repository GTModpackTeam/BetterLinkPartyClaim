package com.github.gtexpert.blpc.common.command.admin;

import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.github.gtexpert.blpc.api.party.IPartyProvider;
import com.github.gtexpert.blpc.api.party.Party;
import com.github.gtexpert.blpc.api.party.PartyProviderRegistry;
import com.github.gtexpert.blpc.common.BLPCSaveHandler;
import com.github.gtexpert.blpc.common.command.BLPCCommandHelper;
import com.github.gtexpert.blpc.common.party.PartyManagerData;

public class RenameCommand extends AdminSubCommand {

    private static final Pattern NAMES = Pattern
            .compile("(?:\"([^\"]+)\"|([^\\s\"]+))\\s+(?:\"([^\"]+)\"|([^\\s\"]+))");

    @Override
    public @NotNull String getName() {
        return "rename";
    }

    @Override
    public @NotNull String getUsage(@NotNull ICommandSender sender) {
        return "/blpc admin rename <partyName> <newName> (quote names containing spaces)";
    }

    @Override
    public void execute(@NotNull MinecraftServer server, @NotNull ICommandSender sender,
                        String @NotNull [] args) throws CommandException {
        String[] names = parseNames(String.join(" ", args));
        if (names == null) throw new CommandException(getUsage(sender));
        Party party = BLPCCommandHelper.requirePartyByName(names[0]);
        String newName = names[1].trim();
        if (newName.isEmpty() || newName.length() > 32) throw new CommandException("command.blpc.rename.invalid");
        IPartyProvider provider = PartyProviderRegistry.get();
        Party existing = provider.findByName(newName);
        // A linked party's own BLPC record may still carry an earlier name.
        if (existing != null && !existing.getPartyId().equals(party.getPartyId()) &&
                !existing.getPartyId().equals(provider.getLegacyRelationId(party))) {
            throw new CommandException("command.blpc.rename.duplicate", newName);
        }
        String oldName = party.getName();
        PartyManagerData data = PartyManagerData.getInstance();
        if (!provider.renameByAdmin(party, newName)) throw new CommandException("command.blpc.rename.failed");
        data.preserveConfiguredServerParty(provider.getLegacyRelationId(party), oldName);
        BLPCSaveHandler.INSTANCE.markDirty();
        provider.syncToAll();
        sender.sendMessage(new TextComponentTranslation("command.blpc.rename.success", oldName, newName));
    }

    @Override
    public @NotNull List<String> getTabCompletions(@NotNull MinecraftServer server, @NotNull ICommandSender sender,
                                                   String @NotNull [] args, @Nullable BlockPos pos) {
        if (args.length != 1) return Collections.emptyList();
        return completeName(args[0], BLPCCommandHelper.allPartyNames());
    }

    /** Matches the name with or without its opening quote; names with spaces are offered quoted. */
    static List<String> completeName(String typed, List<String> names) {
        return names.stream()
                .map(name -> name.contains(" ") ? '"' + name + '"' : name)
                .filter(quoted -> doesStringStartWith(typed,
                        typed.startsWith("\"") ? quoted : quoted.replace("\"", "")))
                .collect(Collectors.toList());
    }

    /** Splits {@code old new}, either side optionally quoted; {@code null} if the boundary is ambiguous. */
    static String[] parseNames(String input) {
        Matcher m = NAMES.matcher(input.trim());
        if (!m.matches()) return null;
        return new String[] { m.group(1) != null ? m.group(1) : m.group(2),
                m.group(3) != null ? m.group(3) : m.group(4) };
    }
}
