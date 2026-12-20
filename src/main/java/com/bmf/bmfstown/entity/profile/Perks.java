package com.bmf.bmfstown.entity.profile;

/**
 * 按职业定义的天赋节点与分支。
 *
 * <h2>结构</h2>
 * 职业可以使用不同数量的节点；各节点按段位开放，通用门槛见
 * {@link SkillTiers#perkUnlockTiers()}。每个已开放的节点可从该职业的分支中选择一项。
 *
 * <h2>为什么用字符串 id 而不是枚举</h2>
 * 节点/分支会随职业增加（农夫、工匠……），字符串
 * {@code "warrior.adept" / "regen"} 直接进存档（{@code perks} 列表），
 * 加新职业不用迁移老数据；枚举删值会让老存档读档崩。
 * id 一旦发布<b>不要改名</b>，改名等于玩家的选择丢失。
 *
 * <h2>语言文件键约定</h2>
 * 节点名：{@code gui.bmfstown.resident.perk.node.<节点序号>}<br>
 * 分支名/描述：{@code gui.bmfstown.resident.perk.bname.<节点序号>.<分支序号>}
 * 与 {@code ...bdesc.<节点序号>.<分支序号>}
 */
public final class Perks {

    // ---- 节点 id（发布后不改名） ----
    public static final String NODE_ADEPT = "warrior.adept";
    public static final String NODE_MASTER = "warrior.master";
    public static final String NODE_LEGENDARY = "warrior.legendary";

    /** 节点 id 数组（下标 = 节点序号，与解锁段位/语言键对齐）。 */
    private static final String[] WARRIOR_NODE_IDS = {NODE_ADEPT, NODE_MASTER, NODE_LEGENDARY};

    /**
     * 各节点的分支 id（[节点序号][分支序号]，0 = 防御侧，1 = 进攻侧）。
     * 发布后<b>不改名</b>——存档里存的就是这些字符串。
     */
    private static final String[][] WARRIOR_BRANCH_IDS = {
            {"regen", "strong"},     // 精通：再生 / 强壮
            {"bulwark", "hunt"},     // 大师：坚盾 / 追猎
            {"taunt", "execute"},    // 传奇：嘲讽 / 斩杀
    };

    // ---- 工人节点（v0.8.1，与战士树同构：3 节点 × 2 分支） ----

    /** 工人精通：效率（快但饿得快）/ 节能（慢但省粮）。 */
    public static final String NODE_W_ADEPT = "worker.adept";
    /** 工人大师：布线（传递/改变信号）/ 机关（接收信号）——决定解锁哪一域配方。 */
    public static final String NODE_W_MASTER = "worker.master";
    /** 工人传奇：开源 / 节流。 */
    public static final String NODE_W_LEGEND = "worker.legend";

    private static final String[] WORKER_NODE_IDS = {NODE_W_ADEPT, NODE_W_MASTER, NODE_W_LEGEND};

    private static final String[][] WORKER_BRANCH_IDS = {
            {"efficiency", "frugal"},    // 精通：效率 / 节能
            {"wiring", "mechanism"},     // 大师：布线 / 机关
            {"opensource", "thrift"},    // 传奇：开源 / 节流
    };

    // ---- 学者节点（v0.10.3，与战士/工人树同构；节点二 B 位待补第二分支） ----

    /**
     * 学者精通：辩证法（写 perk 书时写书效率额外乘对应学科效率，
     * 成书双涨经验）/ 分工（写书效率 +20%，非学者经验永久锁涨——
     * <b>不限当前职业</b>，选了就永久是"只会写书的人"）。
     */
    public static final String NODE_S_ADEPT = "scholar.adept";
    /**
     * 学者大师：过拟合（每掌握一门知识写书效率 +10%；抽奖 50% 走全量池，
     * 可能出重复书）/ 批注（书带批注标记：写作耗时 ×1.5，闲书阅读心情
     * 加成 ×1.5，他人研读 perk 书习得更快）。
     */
    public static final String NODE_S_MASTER = "scholar.master";
    /** 学者传奇：三门问题（换门模型提升特殊书中签率）/ 活字印刷术（抄书效率 +50%，抄书玩法实装后生效）。 */
    public static final String NODE_S_LEGEND = "scholar.legend";

    private static final String[] SCHOLAR_NODE_IDS = {NODE_S_ADEPT, NODE_S_MASTER, NODE_S_LEGEND};

    private static final String[][] SCHOLAR_BRANCH_IDS = {
            {"dialectics", "division"},   // 精通：辩证法 / 分工
            {"overfit", "annotation"},    // 大师：过拟合 / 批注
            {"monty", "movabletype"},     // 传奇：三门问题 / 活字印刷术
    };

    // ---- 炼金术士节点（v0.12，用户 2026-11-05 定稿；同构 3 节点 × 2 分支） ----

    /** 炼金精通：低温熟成（不耗烈焰粉，速度 −30%）/ 急火快酿（纯度 −0.3，酿造效率 +30%，名字待用户定）。 */
    public static final String NODE_AL_ADEPT = "alchemist.adept";
    /** 炼金大师：医疗石（正面药不窜负面杂质）/ 毒石（负面药不窜正面杂质）。 */
    public static final String NODE_AL_MASTER = "alchemist.master";
    /** 炼金传奇：倍效（药水时长翻倍）/ 升阶（药水效果等级 +1）。 */
    public static final String NODE_AL_LEGEND = "alchemist.legend";

    private static final String[] ALCHEMIST_NODE_IDS = {NODE_AL_ADEPT, NODE_AL_MASTER, NODE_AL_LEGEND};

    private static final String[][] ALCHEMIST_BRANCH_IDS = {
            {"cold_brew", "quickfire"},
            {"medic_stone", "poison_stone"},
            {"double_time", "boost_one"},
    };

    // ---- 烟火工匠节点（v0.13，用户 2026-11-07 拍板；同构 3 节点 × 2 分支） ----
    // A 位=装饰向（随机馈赠），B 位=战斗向（爆炸强化）。开源/节流与工人同名同机制。

    /** 烟火精通：开源（每颗烟花成品 10% 概率多产 1 个，工人同款）/ 破片（爆炸判定半径 +1）。 */
    public static final String NODE_FW_ADEPT = "fireworksman.adept";
    /** 烟火大师：节流（20% 概率整份材料免消耗，工人同款）/ 装药足量（工匠产烟花爆炸伤害 +25%）。 */
    public static final String NODE_FW_MASTER = "fireworksman.master";
    /** 烟火传奇：模具复用（造星时形状物不消耗）/ 回响（首爆后 10t 再爆一次，伤害=第一次的一半）。 */
    public static final String NODE_FW_LEGEND = "fireworksman.legend";

    private static final String[] FIREWORKSMAN_NODE_IDS = {NODE_FW_ADEPT, NODE_FW_MASTER, NODE_FW_LEGEND};

    private static final String[][] FIREWORKSMAN_BRANCH_IDS = {
            {"dye_thrift", "shrapnel"},       // 精通：惜色 / 破片
            {"mod_thrift", "packed"},         // 大师：惜辉 / 装药足量
            {"mold_reuse", "echo"},           // 传奇：模具复用 / 回响
    };

    public static final String NODE_SM_ADEPT = "stonemason.adept";
    public static final String NODE_SM_MASTER = "stonemason.master";
    public static final String HOMOGENIZATION = "homogenization";
    public static final String BATCH_PROCESSING = "batch_processing";
    public static final String METALLURGY = "metallurgy";
    public static final String CRYSTALLOGRAPHY = "crystallography";
    public static final String SILICATE_TECHNOLOGY = "silicate_technology";

    private static final String[] STONEMASON_NODES = {NODE_SM_ADEPT, NODE_SM_MASTER};
    private static final String[][] STONEMASON_BRANCHES = {
            {HOMOGENIZATION, BATCH_PROCESSING},
            {METALLURGY, CRYSTALLOGRAPHY, SILICATE_TECHNOLOGY},
    };

    /** 铁匠暂不设天赋节点与分支，面板不显示天赋区，也不能借用其他职业的节点。 */
    private static final String[] NO_NODES = {};
    private static final String[][] NO_BRANCHES = {};

    public static String[] nodesFor(ProfessionType profession) {
        return nodeIds(profession).clone();
    }

    public static String[][] branchesFor(ProfessionType profession) {
        return copyBranches(branchIds(profession));
    }

    private static String[][] copyBranches(String[][] source) {
        String[][] copy = source.clone();
        for (int i = 0; i < copy.length; i++) {
            copy[i] = source[i].clone();
        }
        return copy;
    }

    public static final String NODE_BS_ADEPT = "blacksmith.adept";
    public static final String NODE_BS_MASTER = "blacksmith.master";
    public static final String NODE_BS_LEGEND = "blacksmith.legend";
    private static final String[] BLACKSMITH_NODES = {NODE_BS_ADEPT, NODE_BS_MASTER, NODE_BS_LEGEND};
    private static final String[][] BLACKSMITH_BRANCHES = {
            {"precision_molds", "hot_work"},
            {"temper", "quench"},
            {"composites", "mechanisms"},
    };

    private static String[] nodeIds(ProfessionType profession) {
        return switch (profession) {
            case WORKER -> WORKER_NODE_IDS;
            case SCHOLAR -> SCHOLAR_NODE_IDS;
            case ALCHEMIST -> ALCHEMIST_NODE_IDS;
            case FIREWORKSMAN -> FIREWORKSMAN_NODE_IDS;
            case STONEMASON -> STONEMASON_NODES;
            case BLACKSMITH -> BLACKSMITH_NODES;
            case null, default -> WARRIOR_NODE_IDS;
        };
    }

    private static String[][] branchIds(ProfessionType profession) {
        return switch (profession) {
            case WORKER -> WORKER_BRANCH_IDS;
            case SCHOLAR -> SCHOLAR_BRANCH_IDS;
            case ALCHEMIST -> ALCHEMIST_BRANCH_IDS;
            case FIREWORKSMAN -> FIREWORKSMAN_BRANCH_IDS;
            case STONEMASON -> STONEMASON_BRANCHES;
            case BLACKSMITH -> BLACKSMITH_BRANCHES;
            case null, default -> WARRIOR_BRANCH_IDS;
        };
    }

    private static final int[] REQUIRED_TIERS = SkillTiers.perkUnlockTiers();

    // 旧 Java 符号只提供初始快照。即使修改其内容，也不再改变服务端判定或面板。
    // 新代码使用 nodesFor、branchesFor 或 SkillTiers.perkUnlockTiers 获取独立快照。
    @Deprecated public static final String[] NODES = WARRIOR_NODE_IDS.clone();
    @Deprecated public static final String[][] BRANCHES = copyBranches(WARRIOR_BRANCH_IDS);
    @Deprecated public static final String[] WORKER_NODES = WORKER_NODE_IDS.clone();
    @Deprecated public static final String[][] WORKER_BRANCHES = copyBranches(WORKER_BRANCH_IDS);
    @Deprecated public static final String[] SCHOLAR_NODES = SCHOLAR_NODE_IDS.clone();
    @Deprecated public static final String[][] SCHOLAR_BRANCHES = copyBranches(SCHOLAR_BRANCH_IDS);
    @Deprecated public static final String[] ALCHEMIST_NODES = ALCHEMIST_NODE_IDS.clone();
    @Deprecated public static final String[][] ALCHEMIST_BRANCHES = copyBranches(ALCHEMIST_BRANCH_IDS);
    @Deprecated public static final String[] FIREWORKSMAN_NODES = FIREWORKSMAN_NODE_IDS.clone();
    @Deprecated public static final String[][] FIREWORKSMAN_BRANCHES = copyBranches(FIREWORKSMAN_BRANCH_IDS);
    @Deprecated public static final int[] UNLOCK_TIER = REQUIRED_TIERS.clone();

    /** 节点 id 前缀 → 归属职业（六域重构：perk 按职业分格后，从节点反查格子）。 */
    public static ProfessionType ownerOf(String node) {
        if (node == null) {
            return ProfessionType.WARRIOR;
        }
        if (node.startsWith("worker.")) {
            return ProfessionType.WORKER;
        }
        if (node.startsWith("scholar.")) {
            return ProfessionType.SCHOLAR;
        }
        if (node.startsWith("alchemist.")) {
            return ProfessionType.ALCHEMIST;
        }
        if (node.startsWith("fireworksman.")) {
            return ProfessionType.FIREWORKSMAN;
        }
        if (node.startsWith("blacksmith.")) {
            return ProfessionType.BLACKSMITH;
        }
        if (node.startsWith("stonemason.")) {
            return ProfessionType.STONEMASON;
        }
        return ProfessionType.WARRIOR;
    }

    /**
     * 服务端校验：该镇民是否有权选择此节点的分支。
     *
     * <p><b>不能信客户端</b>——payload 里的节点/分支必须复核段位与合法性，
     * 改包客户端想跳级选传奇分支时在这里被拒。
     *
     * <p>职业门禁：战士节点只认战士，工人节点只认工人，学者节点只认学者——
     * 拿别的职业 payload 点天赋在这里被拒。
     *
     * @return true = 允许落档
     */
    public static boolean canChoose(com.bmf.bmfstown.entity.domain.Identity identity,
            com.bmf.bmfstown.entity.domain.Growth growth, TraitType trait,
            String node, String branch) {
        ProfessionType profession = identity.profession();
        if (growth.abilitiesSuppressed() || profession == null || profession != ownerOf(node) || profession.mainSkill() == null) {
            return false;
        }
        String[] nodes = nodeIds(profession);
        String[][] branches = branchIds(profession);
        for (int n = 0; n < nodes.length; n++) {
            if (!nodes[n].equals(node)) {
                continue;
            }
            int required = requiredTier(trait, n);
            if (SkillTiers.tierOf(growth.skillXp(profession.mainSkill())) < required) {
                return false;
            }
            for (String option : branches[n]) {
                if (option.equals(branch)) {
                    return true;
                }
            }
            return false;
        }
        return false;
    }

    /** 玩家看到的等级门槛与服务端判定共用，段位下标从 0 开始。 */
    public static int requiredTier(TraitType trait, int node) {
        return trait == TraitType.FOOL_SAGE ? SkillTiers.MAX_TIER : REQUIRED_TIERS[node];
    }

    private Perks() {
    }
}
