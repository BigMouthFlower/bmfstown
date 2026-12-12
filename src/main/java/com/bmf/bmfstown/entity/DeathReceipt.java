package com.bmf.bmfstown.entity;

/** 平台适配层的瞬时防重闩，挂在实际实体实例上；不是历史存储或死亡判定条件。 */
public interface DeathReceipt {
    boolean bmfstown$claimDeath();

    /** 仅镇民成功确认死亡后有值；同一死亡重入保持不变，不作为角色身份。 */
    java.util.UUID bmfstown$deathToken();
}
