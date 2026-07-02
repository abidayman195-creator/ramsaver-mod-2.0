package com.ramsaver;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public class RamSaverConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH =
        FabricLoader.getInstance().getConfigDir().resolve("ramsaver.json");

    // General
    public boolean enabled = true;
    public boolean silentMode = false;
    public int checkIntervalTicks = 100;

    // Umbrales de RAM
    public int memoryPressureThresholdPercent = 80;
    public int memoryRecoveryThresholdPercent = 70;

    // GC
    public boolean allowManualGcHint = true;
    public int sustainedPressureChecksBeforeGc = 3;

    // Render bajo presión
    public int minViewDistance = 4;
    public int minSimulationDistance = 4;
    public float minEntityDistanceScaling = 0.5f;

    // FPS bajo presión
    public int maxFpsUnderPressure = 60;

    // Chunks
    public boolean autoChunkClean = false; // desactivado por defecto porque hace reload visual
    public int chunkCleanIntervalTicks = 12000; // cada 10 minutos

    public static RamSaverConfig load() {
        if (Files.exists(CONFIG_PATH)) {
            try (BufferedReader reader = Files.newBufferedReader(CONFIG_PATH, StandardCharsets.UTF_8)) {
                return GSON.fromJson(reader, RamSaverConfig.class);
            } catch (IOException e) {
                RamSaverMod.LOGGER.warn("[RAM Saver] Error leyendo config, usando valores por defecto.");
            }
        }
        RamSaverConfig config = new RamSaverConfig();
        config.save();
        return config;
    }

    public void save() {
        try (BufferedWriter writer = Files.newBufferedWriter(CONFIG_PATH, StandardCharsets.UTF_8)) {
            GSON.toJson(this, writer);
        } catch (IOException e) {
            RamSaverMod.LOGGER.warn("[RAM Saver] Error guardando config.");
        }
    }
}
