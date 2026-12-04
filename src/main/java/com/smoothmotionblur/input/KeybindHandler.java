package com.smoothmotionblur.input;

import com.smoothmotionblur.SmoothMotionBlurClient;
import com.smoothmotionblur.gui.MotionBlurScreen;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

public final class KeybindHandler {
    private static KeyBinding openSettingsKey;
    private static boolean openRequested;

    private KeybindHandler() {
    }

    public static void register() {
        KeyBinding.Category category = KeyBinding.Category.create(Identifier.of(SmoothMotionBlurClient.MOD_ID, "main"));

        openSettingsKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.smoothmotionblur.open_settings",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_M,
                category
        ));

        ClientTickEvents.END_CLIENT_TICK.register(KeybindHandler::onEndTick);
    }

    /** Used by the /motionblur gui command; the screen opens at the end of the tick so the chat screen cannot close it. */
    public static void requestOpenSettings() {
        openRequested = true;
    }

    private static void onEndTick(MinecraftClient client) {
        while (openSettingsKey.wasPressed()) {
            openRequested = true;
        }
        if (openRequested) {
            openRequested = false;
            if (!(client.currentScreen instanceof MotionBlurScreen)) {
                client.setScreen(new MotionBlurScreen(client.currentScreen));
            }
        }
    }
}
