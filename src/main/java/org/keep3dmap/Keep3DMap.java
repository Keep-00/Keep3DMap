package org.keep3dmap;

import org.keep3dmap.client.MapClient;
import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;

@Mod(value = Keep3DMap.MODID, dist = Dist.CLIENT)
public class Keep3DMap {
    public static final String MODID = "keep3dmap";
    public static final Logger LOGGER = LogUtils.getLogger();

    public Keep3DMap(IEventBus modEventBus, ModContainer modContainer) {
        MapClient.init(modEventBus, modContainer);
    }
}
