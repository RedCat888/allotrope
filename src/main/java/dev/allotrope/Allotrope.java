package dev.allotrope;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Allotrope implements ModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("Allotrope");

    @Override
    public void onInitialize() {
        StringBuilder sb = new StringBuilder("Allotrope modules:");
        for (String m : AllotropeConfig.values().keySet()) {
            sb.append(' ').append(m).append('=').append(AllotropeConfig.enabled(m) ? "on" : "off");
        }
        LOG.info(sb.toString());
    }
}
