package io.github.glxyarcane.signshopfabric.client;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SignshopfabricMainClient implements ClientModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("signshop-client");

    @Override
    public void onInitializeClient() {
        LOGGER.info("SignShop client initializing...");

        // Client-side initialization
        // Currently minimal as most logic is server-side
    }
}