package com.github.gtexpert.blpc.common.command.admin;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.github.gtexpert.blpc.api.party.Party;
import com.github.gtexpert.blpc.api.party.PartyProviderRegistry;
import com.github.gtexpert.blpc.api.party.PartyRole;
import com.github.gtexpert.blpc.common.BLPCSaveHandler;
import com.github.gtexpert.blpc.common.command.BLPCCommandHelper;

public class MoveOwnerCommand extends AdminSubCommand {

    @Override
    public @NotNull String getName() {
        return "move-owner";
    }

    @Override
    public @NotNull String getUsage(@NotNull ICommandSender sender) {
        return "/blpc admin move-owner <partyName> <newOwner>";
    }

    @Override
    public void execute(@NotNull MinecraftServer server, @NotNull ICommandSender sender,
                        String @NotNull [] args) throws CommandException {
        if (args.length < 2) {
            throw new CommandException("/blpc admin move-owner <partyName> <newOwner>");
        }

        Party party = BLPCCommandHelper.requirePartyByName(String.join(" ", Arrays.copyOf(args, args.length - 1)));

        var targetId = party.findMemberByUsername(server, args[args.length - 1]);
        if (targetId == null) {
            var profile = server.getPlayerProfileCache().getGameProfileForUsername(args[args.length - 1]);
            if (profile != null && party.isMember(profile.getId())) targetId = profile.getId();
        }
        if (targetId == null) {
            throw new CommandException("Owner player not found: " + args[args.length - 1]);
        }

        if (!PartyProviderRegistry.get().transferOwnership(party, targetId)) {
            throw new CommandException("Could not transfer party ownership");
        }
        PartyProviderRegistry.get().syncToAll();
        BLPCSaveHandler.INSTANCE.markDirty();
        sender.sendMessage(
                new TextComponentTranslation("command.blpc.move_owner.success", party.getName(),
                        args[args.length - 1]));
    }

    @Override
    public @NotNull List<String> getTabCompletions(@NotNull MinecraftServer server,
                                                   @NotNull ICommandSender sender,
                                                   String @NotNull [] args, @Nullable BlockPos targetPos) {
        if (args.length == 1) {
            return getListOfStringsMatchingLastWord(args, BLPCCommandHelper.allPartyNames());
        }
        if (args.length == 2) {
            Party party = BLPCCommandHelper.findPartyByName(args[0]);
            if (party != null) {
                List<String> memberNames = party.getMembers().keySet().stream()
                        .filter(uuid -> party.getRole(uuid) != PartyRole.OWNER)
                        .map(uuid -> BLPCCommandHelper.resolveName(server, party, uuid))
                        .collect(Collectors.toList());
                return getListOfStringsMatchingLastWord(args, memberNames);
            }
            return getListOfStringsMatchingLastWord(args, server.getOnlinePlayerNames());
        }
        return Collections.emptyList();
    }
}
