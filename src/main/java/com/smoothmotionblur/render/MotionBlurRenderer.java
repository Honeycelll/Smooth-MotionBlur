package com.smoothmotionblur.render;

import com.smoothmotionblur.SmoothMotionBlurClient;
import com.smoothmotionblur.config.MotionBlurConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.Screen;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

/**
 * Lightweight frame-accumulation motion blur plus a pyramid-blit blur for GUI backgrounds.
 *
 * <p>Motion blur: one fullscreen triangle that alpha-blends last frame's image over the new frame,
 * then one framebuffer blit that stores the result as the next "history". No multi-pass shaders.
 * Cost is one draw call and one blit per frame, with exactly one extra RGBA8 texture.
 *
 * <p>GUI blur: a handful of linear-filtered blits down a mip-like pyramid and back up, followed by a
 * faint cool-coloured tint. No shader needed for the blur itself.
 *
 * <p>All GL state that is touched is saved and restored, so Minecraft's own state tracking stays valid.
 */
public final class MotionBlurRenderer {
    private static final int UI_LEVELS = 4;
    /** A gap between frames longer than this (loading, alt-tab) resets the history. */
    private static final double MAX_FRAME_GAP_SECONDS = 0.25;

    private static final String VERTEX_SOURCE = """
            #version 330 core
            void main() {
                vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private static final String FRAGMENT_SOURCE = """
            #version 330 core
            uniform sampler2D uTex;
            uniform int uMode;
            uniform vec4 uColor;
            out vec4 fragColor;
            void main() {
                if (uMode == 0) {
                    vec3 c = texelFetch(uTex, ivec2(gl_FragCoord.xy), 0).rgb;
                    fragColor = vec4(c, uColor.a);
                } else {
                    fragColor = uColor;
                }
            }
            """;

    private static final Target HISTORY = new Target();
    private static final Target[] PYRAMID = new Target[UI_LEVELS];

    static {
        for (int i = 0; i < UI_LEVELS; i++) {
            PYRAMID[i] = new Target();
        }
    }

    private static boolean failed;
    private static boolean historyValid;
    private static long lastFrameNanos;

    private static int program;
    private static int vao;
    private static int uniformTex;
    private static int uniformMode;
    private static int uniformColor;

    private static int validatedTexture = -1;
    private static int validatedWidth;
    private static int validatedHeight;

    private MotionBlurRenderer() {
    }

    // ------------------------------------------------------------------------------------------
    // Entry points
    // ------------------------------------------------------------------------------------------

    /** Called once per frame by the GameRenderer mixin, after the world is rendered and before the GUI. */
    public static void onWorldRendered(MinecraftClient client) {
        if (failed) {
            return;
        }

        MotionBlurConfig cfg = MotionBlurConfig.get();
        boolean motion = cfg.enabled && cfg.strength > 0;
        Screen screen = client.currentScreen;
        boolean ui = cfg.hudBlur && screen != null && !(screen instanceof ChatScreen);

        if (!motion) {
            historyValid = false;
            lastFrameNanos = 0L;
            if (HISTORY.allocated()) {
                HISTORY.release();
            }
        }
        if (!ui) {
            releasePyramid();
        }
        if (!motion && !ui) {
            return;
        }

        try {
            process(client, cfg, motion, ui);
        } catch (Throwable t) {
            failed = true;
            SmoothMotionBlurClient.LOGGER.error("Smooth Motion Blur hit a rendering error and has disabled itself", t);
            try {
                shutdown();
            } catch (Throwable ignored) {
                // nothing more we can do
            }
        }
    }

    /** Frees every GL object this class created. Safe to call multiple times. */
    public static void shutdown() {
        HISTORY.release();
        releasePyramid();
        if (program != 0) {
            GL20C.glDeleteProgram(program);
            program = 0;
        }
        if (vao != 0) {
            GL30C.glDeleteVertexArrays(vao);
            vao = 0;
        }
        historyValid = false;
        validatedTexture = -1;
    }

    // ------------------------------------------------------------------------------------------
    // Frame processing
    // ------------------------------------------------------------------------------------------

    private static void process(MinecraftClient client, MotionBlurConfig cfg, boolean motion, boolean ui) {
        int width = client.getWindow().getFramebufferWidth();
        int height = client.getWindow().getFramebufferHeight();
        if (width <= 0 || height <= 0) {
            historyValid = false;
            return;
        }

        SavedState saved = SavedState.capture();
        try {
            int mainFbo = saved.drawFbo;
            if (!isMainTarget(mainFbo, width, height)) {
                historyValid = false;
                return;
            }

            ensureProgram();

            boolean reallocated = false;
            if (motion) {
                reallocated = HISTORY.ensure(width, height);
            }
            if (ui) {
                for (int i = 0; i < UI_LEVELS; i++) {
                    PYRAMID[i].ensure(Math.max(1, width >> (i + 1)), Math.max(1, height >> (i + 1)));
                }
            }

            GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
            GL11C.glDisable(GL11C.GL_DEPTH_TEST);
            GL11C.glDisable(GL11C.GL_CULL_FACE);
            GL11C.glColorMask(true, true, true, true);
            GL33C.glBindSampler(0, 0);
            GL11C.glViewport(0, 0, width, height);

            if (motion) {
                motionBlurPass(cfg, mainFbo, width, height, reallocated);
            }
            if (ui) {
                uiBlurPass(mainFbo, width, height);
            }
        } finally {
            saved.restore();
        }
    }

    private static void motionBlurPass(MotionBlurConfig cfg, int mainFbo, int width, int height, boolean reallocated) {
        long now = System.nanoTime();
        double dt = lastFrameNanos == 0L ? 0.0 : (now - lastFrameNanos) / 1.0e9;
        lastFrameNanos = now;

        boolean canBlend = historyValid && !reallocated && dt > 0.0 && dt < MAX_FRAME_GAP_SECONDS;

        if (canBlend) {
            GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, mainFbo);
            float weight = historyWeight(cfg.strength, dt);
            drawFullscreen(0, HISTORY.tex, 0f, 0f, 0f, weight);
            GL11C.glDisable(GL11C.GL_BLEND);
        }

        // The blended image becomes next frame's history.
        blit(mainFbo, width, height, HISTORY.fbo, width, height, GL11C.GL_NEAREST);
        GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, mainFbo);
        historyValid = true;
    }

    private static void uiBlurPass(int mainFbo, int width, int height) {
        // Downsample: each linear blit averages 2x2 pixels.
        int srcFbo = mainFbo;
        int srcW = width;
        int srcH = height;
        for (int i = 0; i < UI_LEVELS; i++) {
            Target t = PYRAMID[i];
            blit(srcFbo, srcW, srcH, t.fbo, t.w, t.h, GL11C.GL_LINEAR);
            srcFbo = t.fbo;
            srcW = t.w;
            srcH = t.h;
        }
        // Upsample progressively; every bilinear step smooths the previous one.
        for (int i = UI_LEVELS - 1; i >= 1; i--) {
            Target from = PYRAMID[i];
            Target to = PYRAMID[i - 1];
            blit(from.fbo, from.w, from.h, to.fbo, to.w, to.h, GL11C.GL_LINEAR);
        }
        blit(PYRAMID[0].fbo, PYRAMID[0].w, PYRAMID[0].h, mainFbo, width, height, GL11C.GL_LINEAR);

        // Faint cool tint so the foreground UI pops.
        GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, mainFbo);
        drawFullscreen(1, 0, 0.04f, 0.07f, 0.13f, 0.28f);
        GL11C.glDisable(GL11C.GL_BLEND);
    }

    /**
     * Weight of the previous frame in the new image. At or below 60 FPS the weight is constant per
     * frame (like a fixed shutter angle, so 30 and 60 FPS recordings both look smooth). Above 60 FPS
     * the weight rises so the trail keeps roughly the same length in time.
     */
    private static float historyWeight(int strengthPercent, double dt) {
        double s = strengthPercent / 100.0;
        double weightAt60 = 0.85 * s;
        double exponent = Math.min(1.0, Math.max(0.5, dt * 60.0));
        return (float) Math.min(0.92, Math.pow(weightAt60, exponent));
    }

    // ------------------------------------------------------------------------------------------
    // GL helpers
    // ------------------------------------------------------------------------------------------

    /** Checks that the framebuffer bound for drawing is a texture-backed target the size of the window. */
    private static boolean isMainTarget(int fbo, int width, int height) {
        if (fbo == 0) {
            return false;
        }
        int type = GL30C.glGetFramebufferAttachmentParameteri(GL30C.GL_DRAW_FRAMEBUFFER,
                GL30C.GL_COLOR_ATTACHMENT0, GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
        if (type != GL11C.GL_TEXTURE) {
            return false;
        }
        int tex = GL30C.glGetFramebufferAttachmentParameteri(GL30C.GL_DRAW_FRAMEBUFFER,
                GL30C.GL_COLOR_ATTACHMENT0, GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
        if (tex == validatedTexture && width == validatedWidth && height == validatedHeight) {
            return true;
        }

        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, tex);
        int tw = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_WIDTH);
        int th = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_HEIGHT);
        // Clear any error flag a non-2D texture may have raised.
        for (int i = 0; i < 4 && GL11C.glGetError() != GL11C.GL_NO_ERROR; i++) {
            // drain
        }
        if (tw == width && th == height) {
            validatedTexture = tex;
            validatedWidth = width;
            validatedHeight = height;
            return true;
        }
        return false;
    }

    private static void blit(int srcFbo, int srcW, int srcH, int dstFbo, int dstW, int dstH, int filter) {
        GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, srcFbo);
        GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, dstFbo);
        GL30C.glBlitFramebuffer(0, 0, srcW, srcH, 0, 0, dstW, dstH, GL11C.GL_COLOR_BUFFER_BIT, filter);
    }

    /** mode 0: sample the texture and write it with alpha = a. mode 1: write a flat colour. Alpha blended. */
    private static void drawFullscreen(int mode, int texture, float r, float g, float b, float a) {
        GL20C.glUseProgram(program);
        if (mode == 0) {
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
            GL20C.glUniform1i(uniformTex, 0);
        }
        GL20C.glUniform1i(uniformMode, mode);
        GL20C.glUniform4f(uniformColor, r, g, b, a);

        GL11C.glEnable(GL11C.GL_BLEND);
        GL20C.glBlendEquationSeparate(GL14C.GL_FUNC_ADD, GL14C.GL_FUNC_ADD);
        GL14C.glBlendFuncSeparate(GL11C.GL_SRC_ALPHA, GL11C.GL_ONE_MINUS_SRC_ALPHA, GL11C.GL_ZERO, GL11C.GL_ONE);

        GL30C.glBindVertexArray(vao);
        GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
    }

    private static void ensureProgram() {
        if (program != 0) {
            return;
        }
        int vs = compile(GL20C.GL_VERTEX_SHADER, VERTEX_SOURCE);
        int fs = compile(GL20C.GL_FRAGMENT_SHADER, FRAGMENT_SOURCE);
        int p = GL20C.glCreateProgram();
        GL20C.glAttachShader(p, vs);
        GL20C.glAttachShader(p, fs);
        GL20C.glLinkProgram(p);
        GL20C.glDeleteShader(vs);
        GL20C.glDeleteShader(fs);
        if (GL20C.glGetProgrami(p, GL20C.GL_LINK_STATUS) == 0) {
            String log = GL20C.glGetProgramInfoLog(p);
            GL20C.glDeleteProgram(p);
            throw new IllegalStateException("Motion blur shader failed to link: " + log);
        }
        program = p;
        uniformTex = GL20C.glGetUniformLocation(p, "uTex");
        uniformMode = GL20C.glGetUniformLocation(p, "uMode");
        uniformColor = GL20C.glGetUniformLocation(p, "uColor");
        vao = GL30C.glGenVertexArrays();
    }

    private static int compile(int type, String source) {
        int shader = GL20C.glCreateShader(type);
        GL20C.glShaderSource(shader, source);
        GL20C.glCompileShader(shader);
        if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == 0) {
            String log = GL20C.glGetShaderInfoLog(shader);
            GL20C.glDeleteShader(shader);
            throw new IllegalStateException("Motion blur shader failed to compile: " + log);
        }
        return shader;
    }

    private static void releasePyramid() {
        for (Target t : PYRAMID) {
            if (t.allocated()) {
                t.release();
            }
        }
    }

    // ------------------------------------------------------------------------------------------
    // A texture plus the framebuffer that renders into it
    // ------------------------------------------------------------------------------------------

    private static final class Target {
        int tex;
        int fbo;
        int w;
        int h;

        boolean allocated() {
            return tex != 0;
        }

        /** Creates or resizes the target. Returns true when the contents were (re)allocated. */
        boolean ensure(int newW, int newH) {
            if (tex != 0 && w == newW && h == newH) {
                return false;
            }
            if (tex == 0) {
                tex = GL11C.glGenTextures();
                fbo = GL30C.glGenFramebuffers();
            }
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, tex);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_BASE_LEVEL, 0);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA8, newW, newH, 0,
                    GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, 0L);

            GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, fbo);
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0,
                    GL11C.GL_TEXTURE_2D, tex, 0);
            int status = GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER);
            if (status != GL30C.GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("Framebuffer incomplete: 0x" + Integer.toHexString(status));
            }
            w = newW;
            h = newH;
            return true;
        }

        void release() {
            if (fbo != 0) {
                GL30C.glDeleteFramebuffers(fbo);
            }
            if (tex != 0) {
                GL11C.glDeleteTextures(tex);
            }
            tex = 0;
            fbo = 0;
            w = 0;
            h = 0;
        }
    }

    // ------------------------------------------------------------------------------------------
    // Snapshot of every piece of GL state this class changes
    // ------------------------------------------------------------------------------------------

    private static final class SavedState {
        int readFbo;
        int drawFbo;
        int program;
        int vao;
        int activeTexture;
        int texture2d;
        int sampler;
        boolean blend;
        boolean depthTest;
        boolean cullFace;
        boolean scissor;
        int srcRgb;
        int dstRgb;
        int srcAlpha;
        int dstAlpha;
        int eqRgb;
        int eqAlpha;
        final int[] viewport = new int[4];
        final boolean[] colorMask = new boolean[4];

        static SavedState capture() {
            SavedState s = new SavedState();
            s.readFbo = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
            s.drawFbo = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
            s.program = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
            s.vao = GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING);

            s.activeTexture = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
            s.texture2d = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
            s.sampler = GL11C.glGetInteger(GL33C.GL_SAMPLER_BINDING);

            s.blend = GL11C.glIsEnabled(GL11C.GL_BLEND);
            s.depthTest = GL11C.glIsEnabled(GL11C.GL_DEPTH_TEST);
            s.cullFace = GL11C.glIsEnabled(GL11C.GL_CULL_FACE);
            s.scissor = GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST);

            s.srcRgb = GL11C.glGetInteger(GL14C.GL_BLEND_SRC_RGB);
            s.dstRgb = GL11C.glGetInteger(GL14C.GL_BLEND_DST_RGB);
            s.srcAlpha = GL11C.glGetInteger(GL14C.GL_BLEND_SRC_ALPHA);
            s.dstAlpha = GL11C.glGetInteger(GL14C.GL_BLEND_DST_ALPHA);
            s.eqRgb = GL11C.glGetInteger(GL20C.GL_BLEND_EQUATION_RGB);
            s.eqAlpha = GL11C.glGetInteger(GL20C.GL_BLEND_EQUATION_ALPHA);

            GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, s.viewport);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                ByteBuffer mask = stack.malloc(4);
                GL11C.glGetBooleanv(GL11C.GL_COLOR_WRITEMASK, mask);
                for (int i = 0; i < 4; i++) {
                    s.colorMask[i] = mask.get(i) != 0;
                }
            }
            return s;
        }

        void restore() {
            GL30C.glBindVertexArray(vao);
            GL20C.glUseProgram(program);

            GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture2d);
            GL33C.glBindSampler(0, sampler);
            GL13C.glActiveTexture(activeTexture);

            GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, readFbo);
            GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, drawFbo);

            GL14C.glBlendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
            GL20C.glBlendEquationSeparate(eqRgb, eqAlpha);
            setEnabled(GL11C.GL_BLEND, blend);
            setEnabled(GL11C.GL_DEPTH_TEST, depthTest);
            setEnabled(GL11C.GL_CULL_FACE, cullFace);
            setEnabled(GL11C.GL_SCISSOR_TEST, scissor);

            GL11C.glColorMask(colorMask[0], colorMask[1], colorMask[2], colorMask[3]);
            GL11C.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        }

        private static void setEnabled(int capability, boolean on) {
            if (on) {
                GL11C.glEnable(capability);
            } else {
                GL11C.glDisable(capability);
            }
        }
    }
}
