package com.bmf.bmfstown.material;

import net.minecraft.server.level.ServerPlayer;

/** 服务端菜单及其结果槽共享的城镇兑换检查。 */
public interface MasonStonecutter {
    boolean bmfstown$canTakeMaterial();

    void bmfstown$refreshMaterials(ServerPlayer player);
}
