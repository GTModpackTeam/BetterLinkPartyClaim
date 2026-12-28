package com.github.gtexpert.blpc.common.command;

import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.github.gtexpert.blpc.api.party.Party;
import com.github.gtexpert.blpc.api.party.PartyProviderRegistry;
import com.github.gtexpert.blpc.common.BLPCSaveHandler;

public class DeclineCommand extends PlayerCommand {

    @Override
    public @NotNull String getName() {
        return "decline";
    }

    @Override
    public @NotNull String getUsage(@NotNull ICommandSender sender) {
        return "/blpc decline <partyName>";
    }

    @Override
    public void execute(@NotNull MinecraftServer server, @NotNull ICommandSender sender,
                        String @NotNull [] args) throws CommandException {
        if (args.length < 1) {
            throw new CommandException("/blpc decline <partyName>");
        }
        EntityPlayerMP player = getCommandSenderAsPlayer(sender);
        Party party = BLPCCommandHelper.requirePartyByName(String.join(" ", args));
        if (!PartyProviderRegistry.get().declineInvite(party, player.getUniqueID())) {
            throw new CommandException("No pending invite from party: " + String.join(" ", args));
        }

        PartyProviderRegistry.get().syncToAll();
        BLPCSaveHandler.INSTANCE.markDirty();
        sender.sendMessage(new TextComponentTranslation("command.blpc.decline.success", party.getName()));
    }

    @Override
    public @NotNull List<String> getTabCompletions(@NotNull MinecraftServer server,
                                                   @NotNull ICommandSender sender,
                                                   String @NotNull [] args, @Nullable BlockPos targetPos) {
        if (!(sender instanceof EntityPlayerMP player)) return Collections.emptyList();
        List<String> names = BLPCCommandHelper.pendingInvitesFor(player.getUniqueID()).stream()
                .map(Party::getName)
                .collect(Collectors.toList());
        return getListOfStringsMatchingLastWord(args, BLPCCommandHelper.nextNameWords(args, names));
    }
}
