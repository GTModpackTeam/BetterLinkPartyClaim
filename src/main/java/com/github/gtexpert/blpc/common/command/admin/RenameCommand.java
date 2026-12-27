package com.github.gtexpert.blpc.common.command.admin;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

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

    @Override
    public @NotNull String getName() {
        return "rename";
    }

    @Override
    public @NotNull String getUsage(@NotNull ICommandSender sender) {
        return "/blpc admin rename <partyName> <newName>";
    }

    @Override
    public void execute(@NotNull MinecraftServer server, @NotNull ICommandSender sender,
                        String @NotNull [] args) throws CommandException {
        if (args.length < 2) throw new CommandException(getUsage(sender));
        Party party = BLPCCommandHelper.requirePartyByName(String.join(" ", Arrays.copyOf(args, args.length - 1)));
        String newName = args[args.length - 1].trim();
        if (newName.isEmpty() || newName.length() > 32) throw new CommandException("command.blpc.rename.invalid");
        IPartyProvider provider = PartyProviderRegistry.get();
        Party existing = provider.findByName(newName);
        if (existing != null && !existing.getPartyId().equals(party.getPartyId())) {
            throw new CommandException("command.blpc.rename.duplicate", newName);
        }
        String oldName = party.getName();
        PartyManagerData data = PartyManagerData.getInstance();
        if (!provider.renameByAdmin(party, newName)) throw new CommandException("command.blpc.rename.failed");
        data.preserveConfiguredServerParty(party.getPartyId(), oldName);
        BLPCSaveHandler.INSTANCE.markDirty();
        provider.syncToAll();
        sender.sendMessage(new TextComponentTranslation("command.blpc.rename.success", oldName, newName));
    }

    @Override
    public @NotNull List<String> getTabCompletions(@NotNull MinecraftServer server, @NotNull ICommandSender sender,
                                                   String @NotNull [] args, @Nullable BlockPos pos) {
        return args.length == 1 ? getListOfStringsMatchingLastWord(args, BLPCCommandHelper.allPartyNames()) :
                Collections.emptyList();
    }
}
