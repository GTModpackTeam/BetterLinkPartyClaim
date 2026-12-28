package com.github.gtexpert.blpc.common.command;

import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;

import org.jetbrains.annotations.NotNull;

import com.github.gtexpert.blpc.api.party.Party;
import com.github.gtexpert.blpc.api.party.PartyProviderRegistry;
import com.github.gtexpert.blpc.common.chunk.ChunkManagerData;
import com.github.gtexpert.blpc.common.chunk.ClaimedChunkData;

public class HereCommand extends PlayerCommand {

    @Override
    public @NotNull String getName() {
        return "here";
    }

    @Override
    public @NotNull String getUsage(@NotNull ICommandSender sender) {
        return "/blpc here";
    }

    @Override
    public void execute(@NotNull MinecraftServer server, @NotNull ICommandSender sender,
                        String @NotNull [] args) throws CommandException {
        EntityPlayerMP player = getCommandSenderAsPlayer(sender);
        BlockPos pos = player.getPosition();
        int chunkX = pos.getX() >> 4;
        int chunkZ = pos.getZ() >> 4;
        int dim = player.world.provider.getDimension();

        ClaimedChunkData claim = ChunkManagerData.getInstance().getClaim(chunkX, chunkZ, dim);
        if (claim == null) {
            sender.sendMessage(new TextComponentTranslation("command.blpc.here.wilderness", chunkX, chunkZ));
            return;
        }

        Party party = PartyProviderRegistry.get().getEffectiveParty(claim.ownerUUID);
        String partyName = party == null || party.getName().isEmpty() ? "-" : party.getName();
        if (claim.isForceLoaded) {
            sender.sendMessage(new TextComponentTranslation("command.blpc.here.claimed_force",
                    chunkX, chunkZ, partyName, claim.ownerName));
        } else {
            sender.sendMessage(new TextComponentTranslation("command.blpc.here.claimed",
                    chunkX, chunkZ, partyName, claim.ownerName));
        }
    }
}
