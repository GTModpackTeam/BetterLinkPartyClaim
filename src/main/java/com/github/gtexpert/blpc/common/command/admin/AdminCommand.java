package com.github.gtexpert.blpc.common.command.admin;

import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.server.command.CommandTreeBase;

import org.jetbrains.annotations.NotNull;

import com.github.gtexpert.blpc.api.util.PermissionUtil;

public class AdminCommand extends CommandTreeBase {

    public AdminCommand() {
        addSubcommand(new MoveOwnerCommand());
        addSubcommand(new KickCommand());
        addSubcommand(new DisbandCommand());
        addSubcommand(new AddCommand());
        addSubcommand(new RenameCommand());
    }

    @Override
    public @NotNull String getName() {
        return "admin";
    }

    @Override
    public @NotNull String getUsage(@NotNull ICommandSender sender) {
        return "/blpc admin <move-owner|kick|disband|add|rename>";
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 3;
    }

    @Override
    public boolean checkPermission(@NotNull MinecraftServer server, @NotNull ICommandSender sender) {
        return PermissionUtil.hasAdminPermission(sender);
    }
}
