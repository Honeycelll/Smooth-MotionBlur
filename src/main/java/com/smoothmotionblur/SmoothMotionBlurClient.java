package com.smoothmotionblur;

import com.smoothmotionblur.command.MotionBlurCommand;
import com.smoothmotionblur.config.MotionBlurConfig;
import com.smoothmotionblur.input.KeybindHandler;
import com.smoothmotionblur.render.MotionBlurRenderer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class SmoothMotionBlurClient implements ClientModInitializer {
    public static final String MOD_ID = "smoothmotionblur";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitializeClient() {
        MotionBlurConfig.load();
        KeybindHandler.register();
        MotionBlurCommand.register();

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            MotionBlurConfig.save();
            MotionBlurRenderer.shutdown();
        });

        LOGGER.info("Smooth Motion Blur loaded");
    }
}
