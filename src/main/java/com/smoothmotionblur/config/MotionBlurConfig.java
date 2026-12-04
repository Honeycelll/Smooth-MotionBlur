package com.smoothmotionblur.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.smoothmotionblur.SmoothMotionBlurClient;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persistent settings, stored in config/smoothmotionblur.json.
 */
public final class MotionBlurConfig {
    /** Strength used by the Recording Mode preset (about a 180 degree shutter at 60 FPS). */
    public static final int RECORDING_STRENGTH = 60;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static MotionBlurConfig instance = new MotionBlurConfig();

    public boolean enabled = true;
    /** 0 - 100 */
    public int strength = 50;
    /** Blur the world behind open GUIs. */
    public boolean hudBlur = true;

    private MotionBlurConfig() {
    }

    public static MotionBlurConfig get() {
        return instance;
    }

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("smoothmotionblur.json");
    }

    public static void load() {
        Path file = path();
        if (Files.exists(file)) {
            try {
                String json = Files.readString(file, StandardCharsets.UTF_8);
                MotionBlurConfig loaded = GSON.fromJson(json, MotionBlurConfig.class);
                if (loaded != null) {
                    instance = loaded;
                }
            } catch (Exception e) {
                SmoothMotionBlurClient.LOGGER.warn("Could not read {}, using defaults", file, e);
                instance = new MotionBlurConfig();
            }
        }
        instance.sanitize();
        save();
    }

    public static synchronized void save() {
        Path file = path();
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(instance), StandardCharsets.UTF_8);
        } catch (IOException e) {
            SmoothMotionBlurClient.LOGGER.warn("Could not write {}", file, e);
        }
    }

    public void setStrength(int value) {
        this.strength = Math.max(0, Math.min(100, value));
    }

    public void applyRecordingPreset() {
        this.enabled = true;
        this.strength = RECORDING_STRENGTH;
    }

    private void sanitize() {
        setStrength(strength);
    }
}
