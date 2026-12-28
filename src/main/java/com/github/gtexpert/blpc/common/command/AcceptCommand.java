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
import net.minecraftforge.common.MinecraftForge;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.github.gtexpert.blpc.api.event.PartyEvent;
import com.github.gtexpert.blpc.api.party.IPartyProvider;
import com.github.gtexpert.blpc.api.party.Party;
import com.github.gtexpert.blpc.api.party.PartyProviderRegistry;
import com.github.gtexpert.blpc.common.BLPCSaveHandler;

public class AcceptCommand extends PlayerCommand {

    @Override
    public @NotNull String getName() {
        return "accept";
    }

    @Override
    public @NotNull String getUsage(@NotNull ICommandSender sender) {
        return "/blpc accept <partyName>";
    }

    @Override
    public void execute(@NotNull MinecraftServer server, @NotNull ICommandSender sender,
                        String @NotNull [] args) throws CommandException {
        if (args.length < 1) {
            throw new CommandException("/blpc accept <partyName>");
        }
        EntityPlayerMP player = getCommandSenderAsPlayer(sender);
        Party party = BLPCCommandHelper.requirePartyByName(String.join(" ", args));
        if (BLPCCommandHelper.pendingInvitesFor(player.getUniqueID()).stream()
                .noneMatch(invite -> invite.getPartyId().equals(party.getPartyId()))) {
            throw new CommandException("No pending invite from party: " + String.join(" ", args));
        }
        if (BLPCCommandHelper.resolveParty(player) != null) {
            throw new CommandException("You are already in a party. Leave first with /blpc leave.");
        }
        if (!party.canAddMember()) {
            throw new CommandException("Party is full.");
        }

        IPartyProvider provider = PartyProviderRegistry.get();
        boolean ok = provider.acceptInvite(player, party.getPartyId());
        if (!ok) {
            throw new CommandException("Failed to accept invite.");
        }
        provider.syncToAll();
        BLPCSaveHandler.INSTANCE.markDirty();
        MinecraftForge.EVENT_BUS.post(
                new PartyEvent.Post.MemberJoined(
                        party.getPartyId(), party.getName(), player.getUniqueID()));
        sender.sendMessage(new TextComponentTranslation("command.blpc.accept.success", party.getName()));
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
