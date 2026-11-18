package com.duelhub;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

@Mod(DuelHub.MODID)
public final class DuelHub {
    public static final String MODID = "duelhub";
    public static final Logger LOG = LogUtils.getLogger();

    public DuelHub(IEventBus modBus) {
        ModContent.register(modBus);
    }
}
