package com.smoothmotionblur.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.smoothmotionblur.config.MotionBlurConfig;
import com.smoothmotionblur.input.KeybindHandler;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

public final class MotionBlurCommand {
    private MotionBlurCommand() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommandManager.literal("motionblur")
                        .executes(ctx -> status(ctx.getSource()))
                        .then(ClientCommandManager.literal("toggle")
                                .executes(ctx -> toggle(ctx.getSource())))
                        .then(ClientCommandManager.literal("gui")
                                .executes(ctx -> gui(ctx.getSource())))
                        .then(ClientCommandManager.argument("strength", IntegerArgumentType.integer(0, 100))
                                .executes(ctx -> setStrength(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "strength"))))));
    }

    private static MutableText prefix() {
        return Text.literal("[").formatted(Formatting.DARK_GRAY)
                .append(Text.literal("Motion Blur").formatted(Formatting.AQUA))
                .append(Text.literal("] ").formatted(Formatting.DARK_GRAY));
    }

    private static int status(FabricClientCommandSource source) {
        MotionBlurConfig cfg = MotionBlurConfig.get();
        source.sendFeedback(prefix()
                .append(Text.literal("Motion blur is ").formatted(Formatting.GRAY))
                .append(stateText(cfg.enabled))
                .append(Text.literal(" at ").formatted(Formatting.GRAY))
                .append(Text.literal(cfg.strength + "%").formatted(Formatting.YELLOW))
                .append(Text.literal(". Usage: /motionblur <0-100> | toggle | gui").formatted(Formatting.GRAY)));
        return 1;
    }

    private static int setStrength(FabricClientCommandSource source, int value) {
        MotionBlurConfig cfg = MotionBlurConfig.get();
        cfg.setStrength(value);
        if (value > 0) {
            cfg.enabled = true;
        }
        MotionBlurConfig.save();

        MutableText message = prefix()
                .append(Text.literal("Strength set to ").formatted(Formatting.GREEN))
                .append(Text.literal(value + "%").formatted(Formatting.YELLOW));
        if (value == 0) {
            message.append(Text.literal(" (no blur)").formatted(Formatting.GRAY));
        }
        source.sendFeedback(message);
        return 1;
    }

    private static int toggle(FabricClientCommandSource source) {
        MotionBlurConfig cfg = MotionBlurConfig.get();
        cfg.enabled = !cfg.enabled;
        MotionBlurConfig.save();

        source.sendFeedback(prefix()
                .append(Text.literal("Motion blur ").formatted(Formatting.GRAY))
                .append(stateText(cfg.enabled)));
        return 1;
    }

    private static int gui(FabricClientCommandSource source) {
        KeybindHandler.requestOpenSettings();
        source.sendFeedback(prefix().append(Text.literal("Opening settings...").formatted(Formatting.GRAY)));
        return 1;
    }

    private static MutableText stateText(boolean enabled) {
        return enabled
                ? Text.literal("enabled").formatted(Formatting.GREEN)
                : Text.literal("disabled").formatted(Formatting.RED);
    }
}
