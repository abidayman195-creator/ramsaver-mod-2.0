package com.ramsaver;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.ParticlesMode;
import net.minecraft.text.Text;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public class RamSaverClient implements ClientModInitializer {

    private int tickCounter = 0;
    private int sustainedPressureCount = 0;
    private boolean optionsLowered = false;

    private int originalViewDistance;
    private int originalSimulationDistance;
    private float originalEntityDistanceScaling;
    private ParticlesMode originalParticlesMode;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);

        // Comando /ramsaver
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(literal("ramsaver")
                .then(literal("status").executes(ctx -> {
                    MemoryStats stats = readMemoryStats();
                    sendChat(ctx.getSource().getClient(),
                        String.format("[RAM Saver] Uso: %d%% (%d MB / %d MB máx) | Ajustes bajados: %s | Modo silencioso: %s",
                            stats.usedPercent, stats.usedMb, stats.maxMb,
                            optionsLowered ? "Sí" : "No",
                            RamSaverMod.CONFIG.silentMode ? "Sí" : "No"), true);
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
                        String.format("[RAM Saver] GC ejecutado. Antes: %d MB, después: %d MB.",
                            before.usedMb, after.usedMb), true);
                    return 1;
                }))
                .then(literal("reload").executes(ctx -> {
                    RamSaverMod.CONFIG = RamSaverConfig.load();
                    sendChat(ctx.getSource().getClient(),
                        "[RAM Saver] Config recargada.", true);
                    return 1;
                }))
                .executes(ctx -> {
                    sendChat(ctx.getSource().getClient(),
                        "[RAM Saver] Comandos: /ramsaver status | silent | gc | reload", true);
                    return 1;
                })
            );
        });

        RamSaverMod.LOGGER.info("[RAM Saver] Cliente listo. Usa /ramsaver para ver estado.");
    }

    private void onClientTick(MinecraftClient client) {
        if (!RamSaverMod.CONFIG.enabled) return;
        if (client.world == null || client.player == null) return;

        tickCounter++;
        if (tickCounter < RamSaverMod.CONFIG.checkIntervalTicks) return;
        tickCounter = 0;

        MemoryStats stats = readMemoryStats();

        if (stats.usedPercent >= RamSaverMod.CONFIG.memoryPressureThresholdPercent) {
            sustainedPressureCount++;
            lowerSettingsIfNeeded(client, stats);

            if (RamSaverMod.CONFIG.allowManualGcHint
                && sustainedPressureCount >= RamSaverMod.CONFIG.sustainedPressureChecksBeforeGc) {
                suggestGarbageCollection(client, stats);
                sustainedPressureCount = 0;
            }
        } else if (stats.usedPercent <= RamSaverMod.CONFIG.memoryRecoveryThresholdPercent) {
            sustainedPressureCount = 0;
            restoreSettingsIfNeeded(client);
        }
    }

    private void lowerSettingsIfNeeded(MinecraftClient client, MemoryStats stats) {
        if (optionsLowered) return;

        originalViewDistance = client.options.getViewDistance().getValue();
        originalSimulationDistance = client.options.getSimulationDistance().getValue();
        originalEntityDistanceScaling = client.options.getEntityDistanceScaling().getValue();
        originalParticlesMode = client.options.getParticles().getValue();

        client.options.getViewDistance().setValue(
            Math.max(RamSaverMod.CONFIG.minViewDistance, originalViewDistance / 2));
        client.options.getSimulationDistance().setValue(
            Math.max(RamSaverMod.CONFIG.minSimulationDistance, originalSimulationDistance / 2));
        client.options.getEntityDistanceScaling().setValue(RamSaverMod.CONFIG.minEntityDistanceScaling);
        client.options.getParticles().setValue(ParticlesMode.MINIMAL);
        client.options.write();

        optionsLowered = true;
        sendChat(client,
            String.format("[RAM Saver] Memoria alta (%d%%), bajando ajustes temporalmente.", stats.usedPercent),
            false); // false = respeta silentMode
    }

    private void restoreSettingsIfNeeded(MinecraftClient client) {
        if (!optionsLowered) return;

        client.options.getViewDistance().setValue(originalViewDistance);
        client.options.getSimulationDistance().setValue(originalSimulationDistance);
        client.options.getEntityDistanceScaling().setValue(originalEntityDistanceScaling);
        client.options.getParticles().setValue(originalParticlesMode);
        client.options.write();

        optionsLowered = false;
        sendChat(client, "[RAM Saver] Memoria estable, ajustes restaurados.", false);
    }

    private void suggestGarbageCollection(MinecraftClient client, MemoryStats stats) {
        long before = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        System.gc();
        long after = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        long savedMb = (before - after) / (1024 * 1024);
        sendChat(client,
            String.format("[RAM Saver] GC ejecutado. Liberados ~%d MB.", savedMb), false);
    }

    /**
     * Envía un mensaje al chat del jugador.
     * @param force si true, ignora silentMode (para comandos manuales del usuario).
     *              si false, respeta silentMode (para mensajes automáticos del mod).
     */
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
