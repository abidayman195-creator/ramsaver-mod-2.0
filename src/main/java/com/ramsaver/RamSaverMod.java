package com.ramsaver;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class RamSaverMod implements ModInitializer {

    public static final Logger LOGGER = LoggerFactory.getLogger("ramsaver");
    public static RamSaverConfig CONFIG;

    @Override
    public void onInitialize() {
        CONFIG = RamSaverConfig.load();
        LOGGER.info("[RAM Saver] Mod cargado.");
    }
}
