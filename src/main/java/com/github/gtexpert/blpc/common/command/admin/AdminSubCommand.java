package com.github.gtexpert.blpc.common.command.admin;

import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;

import org.jetbrains.annotations.NotNull;

import com.github.gtexpert.blpc.api.util.PermissionUtil;

/** Base for privileged {@code /blpc} subcommands. */
public abstract class AdminSubCommand extends CommandBase {

    @Override
    public int getRequiredPermissionLevel() {
        return 3;
    }

    @Override
    public boolean checkPermission(@NotNull MinecraftServer server, @NotNull ICommandSender sender) {
        return PermissionUtil.hasAdminPermission(sender);
    }
}
