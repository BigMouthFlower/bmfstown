package com.bmf.bmfstown.unlock;

import java.util.List;

/**
 * 解锁条目的启动登记（mod 构造期调用一次）。
 *
 * <p>这里登记显式授予型定义，{@code manual} 表示条目不自带触发谓词，
 * 不代表只能用调试命令。工人线索、材质发现和配方书成书等业务会在满足各自条件后
 * 调用 {@link UnlockState#unlockIfNew}；管理命令也可用于调试。
 *
 * <p>战士不登记——初始职业永远可选（{@link JobUnlocks} 里特判）。
 */
public final class UnlockBootstrap {

    public static void register() {
        for (var family : com.bmf.bmfstown.material.MasonMaterials.Family.values()) {
            if (!family.knownByDefault()) {
                UnlockRegistry.define(UnlockDefinition.manual(family.unlockId(), "material",
                        List.of(), family.displayName()));
            }
        }
        UnlockRegistry.define(UnlockDefinition.manual("unlock.job.worker", "job",
                List.of(), "unlock.bmfstown.job.worker.name"));
        UnlockRegistry.define(UnlockDefinition.manual("unlock.job.bookkeeper", "job",
                List.of(), "unlock.bmfstown.job.bookkeeper.name"));
        UnlockRegistry.define(UnlockDefinition.manual("unlock.job.scholar", "job",
                List.of(), "unlock.bmfstown.job.scholar.name"));
    }

    static {
        // ---- 秘传配方（v0.12 炼金，决策 #25）：统一走解锁框架——
        //      手动型定义（配方书写成时 ScholarGoal 显式 unlockIfNew → 统一公告），
        //      广播类型 = "隐藏配方"（msg.bmfstown.unlock.type.alchemy_recipe）。
        //      定义表当前无 UI 消费者，不会污染解锁树页面。 ----
        for (String id : com.bmf.bmfstown.alchemy.ModPotions.SECRETS.keySet()) {
            UnlockRegistry.define(UnlockDefinition.manual(id, "alchemy_recipe", List.of(),
                    "unlock.bmfstown.alchemy." + id.substring("unlock.alchemy.".length()) + ".name"));
        }
    }

    private UnlockBootstrap() {
    }
}
