package com.github.gtexpert.blpc.common.command.admin;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraftforge.common.MinecraftForge;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.mojang.authlib.GameProfile;

import com.github.gtexpert.blpc.api.event.PartyEvent;
import com.github.gtexpert.blpc.api.party.Party;
import com.github.gtexpert.blpc.api.party.PartyProviderRegistry;
import com.github.gtexpert.blpc.common.BLPCSaveHandler;
import com.github.gtexpert.blpc.common.command.BLPCCommandHelper;

public class AddCommand extends AdminSubCommand {

    @Override
    public @NotNull String getName() {
        return "add";
    }

    @Override
    public @NotNull String getUsage(@NotNull ICommandSender sender) {
        return "/blpc admin add <partyName> <player>";
    }

    @Override
    public void execute(@NotNull MinecraftServer server, @NotNull ICommandSender sender,
                        String @NotNull [] args) throws CommandException {
        if (args.length < 2) throw new CommandException(getUsage(sender));
        Party party = BLPCCommandHelper.requirePartyByName(String.join(" ", Arrays.copyOf(args, args.length - 1)));
        GameProfile profile = server.getPlayerProfileCache().getGameProfileForUsername(args[args.length - 1]);
        if (profile == null || profile.getId() == null)
            throw new CommandException("Player not found: " + args[args.length - 1]);
        var provider = PartyProviderRegistry.get();
        if (!provider.addMemberByAdmin(party, profile.getId())) {
            throw new CommandException(
                    "Cannot add player: already in a party, party is full, or operation is unsupported");
        }
        BLPCSaveHandler.INSTANCE.markDirty();
        provider.syncToAll();
        MinecraftForge.EVENT_BUS
                .post(new PartyEvent.Post.MemberJoined(party.getPartyId(), party.getName(), profile.getId()));
        sender.sendMessage(
                new TextComponentTranslation("command.blpc.add.success", profile.getName(), party.getName()));
    }

    @Override
    public @NotNull List<String> getTabCompletions(@NotNull MinecraftServer server, @NotNull ICommandSender sender,
                                                   String @NotNull [] args, @Nullable BlockPos pos) {
        if (args.length == 1) return getListOfStringsMatchingLastWord(args, BLPCCommandHelper.allPartyNames());
        if (args.length == 2) return getListOfStringsMatchingLastWord(args, server.getOnlinePlayerNames());
        return Collections.emptyList();
    }
}
