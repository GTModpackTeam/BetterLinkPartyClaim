package com.github.gtexpert.blpc.api.util;

import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraftforge.server.permission.PermissionAPI;

import org.jetbrains.annotations.NotNull;

/** Server-side Forge permission checks for BLPC and its addons. */
public final class PermissionUtil {

    /** Controls server-wide BLPC administration, independent of party roles. */
    public static final String COMMAND_ADMIN = "blpc.command.admin";

    private PermissionUtil() {}

    /** Checks BLPC administration permission; non-player senders use vanilla level 3. */
    public static boolean hasAdminPermission(@NotNull ICommandSender sender) {
        return hasPermission(sender, COMMAND_ADMIN, 3);
    }

    /**
     * Checks a registered Forge permission node for a server player. For other senders,
     * asks vanilla whether the sender has {@code nonPlayerLevel}, using the node as the command name.
     */
    public static boolean hasPermission(@NotNull ICommandSender sender, @NotNull String node, int nonPlayerLevel) {
        if (sender instanceof EntityPlayerMP player) {
            return PermissionAPI.hasPermission(player, node);
        }
        return sender.canUseCommand(nonPlayerLevel, node);
    }
}
