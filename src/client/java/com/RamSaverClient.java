package com.ramsaver;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.CloudRenderMode;
import net.minecraft.client.option.ParticlesMode;
import net.minecraft.text.Text;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public class RamSaverClient implements ClientModInitializer {

    private int tickCounter = 0;
    private int chunkCleanCounter = 0;
    private int sustainedPressureCount = 0;
    private boolean optionsLowered = false;

    // Valores originales guardados antes de bajar ajustes
    private int originalViewDistance;
    private int originalSimulationDistance;
    private double originalEntityDistanceScaling;
    private ParticlesMode originalParticlesMode;
    private int originalMaxFps;
    private boolean originalVsync;
    private CloudRenderMode originalClouds;
    private boolean originalEntityShadows;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(literal("ramsaver")
                .then(literal("status").executes(ctx -> {
                    MemoryStats stats = readMemoryStats();
                    MinecraftClient client = ctx.getSource().getClient();
                    int fps = client.getCurrentFps();
                    sendChat(client,
                        String.format("[RAM Saver] RAM: %d%% (%d/%d MB) | FPS: %d | Ajustes bajados: %s | Silencioso: %s",
                            stats.usedPercent, stats.usedMb, stats.maxMb, fps,
                            optionsLowered ? "§cSí" : "§aNO",
                            RamSaverMod.CONFIG.silentMode ? "§aSí" : "§cNO"), true);
                    return 1;
                }))
                .then(literal("silent").executes(ctx -> {
                    RamSaverMod.CONFIG.silentMode = !RamSaverMod.CONFIG.silentMode;
                    RamSaverMod.CONFIG.save();
                    sendChat(ctx.getSource().getClient(),
                        "[RAM Saver] Modo silencioso: " +
                            (RamSaverMod.CONFIG.silentMode ? "§aACTIVADO" : "§cDESACTIVADO"), true);
                    return 1;
                }))
                .then(literal("gc").executes(ctx -> {
                    MemoryStats before = readMemoryStats();
                    System.gc();
                    MemoryStats after = readMemoryStats();
                    sendChat(ctx.getSource().getClient(),
                        String.format("[RAM Saver] GC ejecutado. Antes: %d MB → Después: %d MB.",
                            before.usedMb, after.usedMb), true);
                    return 1;
                }))
                .then(literal("reload").executes(ctx -> {
                    RamSaverMod.CONFIG = RamSaverConfig.load();
                    sendChat(ctx.getSource().getClient(), "[RAM Saver] Config recargada.", true);
                    return 1;
                }))
                .then(literal("clean").executes(ctx -> {
                    cleanChunkCache(ctx.getSource().getClient());
                    sendChat(ctx.getSource().getClient(), "[RAM Saver] Caché de chunks limpiada.", true);
                    return 1;
                }))
                .executes(ctx -> {
                    sendChat(ctx.getSource().getClient(),
                        "[RAM Saver] Comandos: status | silent | gc | reload | clean", true);
                    return 1;
                })
            );
        });

        RamSaverMod.LOGGER.info("[RAM Saver] Cliente listo.");
    }

    private void onClientTick(MinecraftClient client) {
        if (!RamSaverMod.CONFIG.enabled) return;
        if (client.world == null || client.player == null) return;

        // Limpieza periódica de chunks para reducir stutters
        chunkCleanCounter++;
        if (chunkCleanCounter >= RamSaverMod.CONFIG.chunkCleanIntervalTicks) {
            chunkCleanCounter = 0;
            if (RamSaverMod.CONFIG.autoChunkClean) {
                cleanChunkCache(client);
            }
        }

        tickCounter++;
        if (tickCounter < RamSaverMod.CONFIG.checkIntervalTicks) return;
        tickCounter = 0;

        MemoryStats stats = readMemoryStats();

        if (stats.usedPercent >= RamSaverMod.CONFIG.memoryPressureThresholdPercent) {
            sustainedPressureCount++;
            lowerSettingsIfNeeded(client, stats);

            if (RamSaverMod.CONFIG.allowManualGcHint
                && sustainedPressureCount >= RamSaverMod.CONFIG.sustainedPressureChecksBeforeGc) {
                suggestGarbageCollection(client);
                sustainedPressureCount = 0;
            }
        } else if (stats.usedPercent <= RamSaverMod.CONFIG.memoryRecoveryThresholdPercent) {
            sustainedPressureCount = 0;
            restoreSettingsIfNeeded(client);
        }
    }

    private void lowerSettingsIfNeeded(MinecraftClient client, MemoryStats stats) {
        if (optionsLowered) return;

        // Guardar valores originales
        originalViewDistance        = client.options.getViewDistance().getValue();
        originalSimulationDistance  = client.options.getSimulationDistance().getValue();
        originalEntityDistanceScaling = client.options.getEntityDistanceScaling().getValue();
        originalParticlesMode       = client.options.getParticles().getValue();
        originalMaxFps              = client.options.getMaxFps().getValue();
        originalVsync               = client.options.getEnableVsync().getValue();
        originalClouds              = client.options.getCloudRenderMode().getValue();
        originalEntityShadows       = client.options.getEntityShadows().getValue();

        // Bajar render/simulación
        client.options.getViewDistance().setValue(
            Math.max(RamSaverMod.CONFIG.minViewDistance, originalViewDistance / 2));
        client.options.getSimulationDistance().setValue(
            Math.max(RamSaverMod.CONFIG.minSimulationDistance, originalSimulationDistance / 2));
        client.options.getEntityDistanceScaling().setValue(RamSaverMod.CONFIG.minEntityDistanceScaling);

        // Partículas mínimas
        client.options.getParticles().setValue(ParticlesMode.MINIMAL);

        // Limitar FPS para liberar recursos (si está por encima del límite bajo presión)
        if (originalMaxFps > RamSaverMod.CONFIG.maxFpsUnderPressure) {
            client.options.getMaxFps().setValue(RamSaverMod.CONFIG.maxFpsUnderPressure);
        }

        // Desactivar VSync para que el límite de FPS sea efectivo
        if (originalVsync) {
            client.options.getEnableVsync().setValue(false);
        }

        // Nubes: desactivar
        client.options.getCloudRenderMode().setValue(CloudRenderMode.OFF);

        // Sombras de entidades: desactivar
        client.options.getEntityShadows().setValue(false);

        client.options.write();
        optionsLowered = true;

        sendChat(client,
            String.format("[RAM Saver] RAM al %d%% — bajando ajustes y limitando FPS a %d.",
                stats.usedPercent, RamSaverMod.CONFIG.maxFpsUnderPressure), false);
    }

    private void restoreSettingsIfNeeded(MinecraftClient client) {
        if (!optionsLowered) return;

        client.options.getViewDistance().setValue(originalViewDistance);
        client.options.getSimulationDistance().setValue(originalSimulationDistance);
        client.options.getEntityDistanceScaling().setValue(originalEntityDistanceScaling);
        client.options.getParticles().setValue(originalParticlesMode);
        client.options.getMaxFps().setValue(originalMaxFps);
        client.options.getEnableVsync().setValue(originalVsync);
        client.options.getCloudRenderMode().setValue(originalClouds);
        client.options.getEntityShadows().setValue(originalEntityShadows);
        client.options.write();

        optionsLowered = false;
        sendChat(client, "[RAM Saver] RAM estable — ajustes restaurados.", false);
    }

    private void suggestGarbageCollection(MinecraftClient client) {
        long before = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        System.gc();
        long after = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        long savedMb = (before - after) / (1024 * 1024);
        sendChat(client, String.format("[RAM Saver] GC ejecutado. ~%d MB liberados.", savedMb), false);
    }

    /**
     * Limpia la caché de chunks para reducir stutters y liberar RAM.
     * Fuerza un reload de los chunks del mundo visible.
     */
    private void cleanChunkCache(MinecraftClient client) {
        if (client.worldRenderer != null) {
            client.worldRenderer.reload();
        }
    }

    private void sendChat(MinecraftClient client, String message, boolean force) {
        if (!force && RamSaverMod.CONFIG.silentMode) return;
        if (client.player != null) {
            client.player.sendMessage(Text.literal(message), false);
        }
    }

    private MemoryStats readMemoryStats() {
        Runtime rt = Runtime.getRuntime();
        long maxMem  = rt.maxMemory();
        long usedMem = rt.totalMemory() - rt.freeMemory();
        int percent  = (int) (usedMem * 100L / maxMem);
        return new MemoryStats(percent, usedMem / (1024 * 1024), maxMem / (1024 * 1024));
    }

    record MemoryStats(int usedPercent, long usedMb, long maxMb) {}
}
