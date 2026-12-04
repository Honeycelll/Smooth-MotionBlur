package com.smoothmotionblur.mixin;

import com.smoothmotionblur.render.MotionBlurRenderer;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    /**
     * Runs once per frame, right after the world and hand are drawn into the main framebuffer and
     * before any GUI is drawn. That is the point where both effects have to be applied:
     * motion blur sees only the 3D scene, and the GUI background blur never touches the GUI itself.
     */
    @Inject(method = "renderWorld", at = @At("TAIL"))
    private void smoothmotionblur$afterWorld(RenderTickCounter renderTickCounter, CallbackInfo ci) {
        MotionBlurRenderer.onWorldRendered(MinecraftClient.getInstance());
    }
}
