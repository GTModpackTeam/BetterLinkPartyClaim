package com.github.gtexpert.blpc.mixins.betterquesting;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Tuple;
import net.minecraftforge.fml.common.FMLCommonHandler;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.github.gtexpert.blpc.api.party.PartyProviderRegistry;
import com.github.gtexpert.blpc.integration.bqu.BQuPartyProvider;

import betterquesting.api.questing.party.IParty;
import betterquesting.network.handlers.NetPartyAction;

@Mixin(value = NetPartyAction.class, remap = false)
public class NetPartyActionMixin {

    @Inject(method = "onServer", at = @At("RETURN"))
    private static void blpc$syncMembership(Tuple<NBTTagCompound, EntityPlayerMP> request, CallbackInfo ci) {
        int action = request.getFirst().getInteger("action");
        if (action < 4 || action > 7) return;
        if (PartyProviderRegistry.get() instanceof BQuPartyProvider provider) provider.syncBlpcParties();
    }

    @Inject(method = "deleteParty", at = @At("HEAD"), cancellable = true)
    private static void blpc$deleteParty(int partyId, CallbackInfo ci) {
        MinecraftServer server = FMLCommonHandler.instance().getMinecraftServerInstance();
        BQuPartyProvider.disbandNative(partyId, server.getWorld(0));
        ci.cancel();
    }

    @Inject(method = "kickUser",
            at = @At(value = "INVOKE",
                     target = "Lbetterquesting/api/questing/party/IParty;kickUser(Ljava/util/UUID;)V"),
            cancellable = true)
    private static void blpc$lastMember(int partyId, EntityPlayerMP sender, IParty party, String username,
                                        int permission, CallbackInfo ci) {
        if (party.getMembers().size() != 1) return;
        BQuPartyProvider.disbandNative(partyId, sender.world);
        ci.cancel();
    }
}
