package com.github.gtexpert.blpc.common.command.admin;

import java.util.List;
import java.util.UUID;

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

public class ServerPartyCommand extends AdminSubCommand {

    @Override
    public @NotNull String getName() {
        return "server";
    }

    @Override
    public @NotNull String getUsage(@NotNull ICommandSender sender) {
        return "/blpc server <partyName>";
    }

    @Override
    public void execute(@NotNull MinecraftServer server, @NotNull ICommandSender sender,
                        String @NotNull [] args) throws CommandException {
        if (args.length < 1) throw new CommandException(getUsage(sender));
        Party party = BLPCCommandHelper.requirePartyByName(String.join(" ", args));
        // The BLPC record id survives BQu link and unlink; a native id does not.
        IPartyProvider provider = PartyProviderRegistry.get();
        PartyManagerData data = PartyManagerData.getInstance();
        UUID previous = data.getServerPartyId();
        data.setServerPartyId(provider.getOrCreateSettingsParty(party).getPartyId());
        // A record shared with another party would send auto-joins there instead.
        Party resolved = provider.findById(data.getServerPartyId());
        if (resolved == null || !resolved.getPartyId().equals(party.getPartyId())) {
            data.setServerPartyId(previous);
            throw new CommandException("command.blpc.server.failed", party.getName());
        }
        BLPCSaveHandler.INSTANCE.markDirty();
        sender.sendMessage(new TextComponentTranslation("command.blpc.server.success", party.getName()));
    }

    @Override
    public @NotNull List<String> getTabCompletions(@NotNull MinecraftServer server, @NotNull ICommandSender sender,
                                                   String @NotNull [] args, @Nullable BlockPos pos) {
        return getListOfStringsMatchingLastWord(args,
                BLPCCommandHelper.nextNameWords(args, BLPCCommandHelper.allPartyNames()));
    }
}
