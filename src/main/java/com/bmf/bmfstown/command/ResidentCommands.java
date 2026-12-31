package com.bmf.bmfstown.command;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.eerie.ExilePreview;
import com.bmf.bmfstown.eerie.Eclipse;
import com.bmf.bmfstown.eerie.LichenPreview;
import net.minecraft.core.BlockPos;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.network.SmithOrderNetwork;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.bmf.bmfstown.entity.domain.Status;
import com.mojang.brigadier.CommandDispatcher;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.town.BuildingPerception;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.world.item.ItemStack;
import com.bmf.bmfstown.town.Town;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.Collection;

/**
 * 调试命令：{@code /bmfstown hunger <目标> <值>} 与 {@code /bmfstown mood ...}。
 *
 * <h2>为什么必须做成命令，而不是用 {@code /data}</h2>
 * 饥饿值存在 {@link Resident#getProfile()} 里，那是
 * {@code SynchedEntityData}（同步字段），<b>不是 NBT</b>。
 * {@code /data get entity} 能看到它只是因为 {@code addAdditionalSaveData}
 * 临时把档案写进了 NBT 快照——那是一次性的副本，改它不会回写内存。
 * 想改真正的值，只能走 Java 代码：{@code setProfile(...)}。
 *
 * <h2>为什么不做成"改完就同步一遍"的 hack</h2>
 * {@code SynchedEntityData.set} 内部就比较新旧值决定是否发包，
 * 所以直接 {@code setProfile} 客户端立刻就能看到，不需要额外发包。
 */
public final class ResidentCommands {

    /**
     * 故事线 id 的补全源（按登记表实时取，新故事上线自动出现）。
     *
     * <p>写成静态常量而不是每个命令内联 lambda：登记表里现在是两条线、
     * 以后会更多，而 debug 子命令有四个位置要补全——copy 四份迟早漏一个。
     */
    private static final com.mojang.brigadier.suggestion.SuggestionProvider<
            CommandSourceStack> HORROR_LINES_SUGGEST = (ctx, builder) ->
            SharedSuggestionProvider.suggest(
                    com.bmf.bmfstown.eerie.HorrorLines.all().stream()
                            .map(com.bmf.bmfstown.eerie.HorrorLines.HorrorLine::id).toList(),
                    builder);

    private ResidentCommands() {
    }

    // The root also serves ordinary players. Gate each administrative branch before Brigadier parses its arguments.
    private static LiteralArgumentBuilder<CommandSourceStack> admin(String name) {
        return Commands.literal(name).requires(source -> source.hasPermission(2));
    }

    /**
     * 注册入口。由 {@code RegisterCommandsEvent} 调用（见 {@code BmfTown}）。
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        // 每条子命令独立 then() 再统一注册，避免一条超长链式调用里
        // 数不清的右括号（之前连续两次"需要';'"就是这么来的）。
        var root = Commands.literal(BmfTown.MOD_ID);
        root.then(Commands.literal("smithorders").executes(ctx -> {
            SmithOrderNetwork.open(ctx.getSource().getPlayerOrException(), null, null);
            return 1;
        }));
        root.then(ExilePreview.command());
        root.then(admin("lichen")
                .then(Commands.literal("start").executes(ctx -> LichenPreview.start(ctx.getSource().getLevel(),
                        BlockPos.containing(ctx.getSource().getPosition()))))
                .then(Commands.literal("stop").executes(ctx -> LichenPreview.stop(ctx.getSource().getServer().overworld()))));
        root.then(admin("eclipse")
                .then(Commands.literal("start").executes(ctx -> Eclipse.start(ctx.getSource().getLevel())))
                .then(Commands.literal("stop").executes(ctx -> Eclipse.stop(ctx.getSource().getServer().overworld()))));

        root.then(admin("fog")
                .then(Commands.literal("start").executes(ctx -> com.bmf.bmfstown.network.FogCue.send(ctx.getSource().getPlayerOrException(), 1)))
                .then(Commands.literal("mine").executes(ctx -> com.bmf.bmfstown.network.FogCue.send(ctx.getSource().getPlayerOrException(), 2)))
                .then(Commands.literal("behind").executes(ctx -> com.bmf.bmfstown.network.FogCue.send(ctx.getSource().getPlayerOrException(), 3)))
                .then(Commands.literal("stop").executes(ctx -> com.bmf.bmfstown.network.FogCue.send(ctx.getSource().getPlayerOrException(), 0)))
                .then(Commands.literal("fast").executes(ctx -> com.bmf.bmfstown.network.FogCue.send(ctx.getSource().getPlayerOrException(), 4)))
                .then(Commands.literal("observe").executes(ctx -> com.bmf.bmfstown.network.FogCue.send(ctx.getSource().getPlayerOrException(), 5))));
        root.then(admin("buildingperception").executes(ctx -> inspectBuildings(ctx.getSource()))
                .then(Commands.literal("view").executes(ctx -> com.bmf.bmfstown.network.PerceptionOverlayPackets.show(ctx.getSource(), false))
                        .then(Commands.literal("rooms").executes(ctx -> com.bmf.bmfstown.network.PerceptionOverlayPackets.showAnalysis(ctx.getSource(), "rooms")))
                        .then(Commands.literal("levels").executes(ctx -> com.bmf.bmfstown.network.PerceptionOverlayPackets.showAnalysis(ctx.getSource(), "levels")))
                        .then(Commands.literal("connections").executes(ctx -> com.bmf.bmfstown.network.PerceptionOverlayPackets.showAnalysis(ctx.getSource(), "connections")))
                        .then(Commands.literal("details").executes(ctx -> com.bmf.bmfstown.network.PerceptionOverlayPackets.showAnalysis(ctx.getSource(), "details"))))
                .then(Commands.literal("clear").executes(ctx -> com.bmf.bmfstown.network.PerceptionOverlayPackets.show(ctx.getSource(), true))));

        var socialTest = admin("socialtest");
        for (var test : com.bmf.bmfstown.leisure.LeisureGoal.SocialTest.values()) {
            String name = test.name().toLowerCase(java.util.Locale.ROOT);
            socialTest.then(Commands.literal(name)
                    .executes(ctx -> testNearestResident(ctx.getSource(), test, name))
                    .then(Commands.argument("targets", EntityArgument.entities())
                            .executes(ctx -> testSocialActivity(ctx.getSource(),
                                    EntityArgument.getEntities(ctx, "targets"), test, name))));
        }
        root.then(socialTest);

        // ---- /bmfstown hunger <目标> <0-20> ----
        root.then(admin("hunger")
                .then(Commands.argument("targets", EntityArgument.entities())
                        .then(Commands.argument("value", IntegerArgumentType.integer(0, Status.MAX_HUNGER))
                                .executes(ctx -> setHunger(
                                        ctx,
                                        EntityArgument.getEntities(ctx, "targets"),
                                        IntegerArgumentType.getInteger(ctx, "value"))))));

        // ---- /bmfstown bookprogress <目标> <0-100> ----
        // 学者调试：直接设置写作中书的研究进度（百分比）。走 gameTime 的
        // 在岗累计用 /time 快进不了——测试全靠这个命令。
        root.then(admin("bookprogress")
                .then(Commands.argument("targets", EntityArgument.entities())
                        .then(Commands.argument("percent", IntegerArgumentType.integer(0, 100))
                                .executes(ctx -> setBookProgress(
                                        ctx,
                                        EntityArgument.getEntities(ctx, "targets"),
                                        IntegerArgumentType.getInteger(ctx, "percent"))))));
        // ---- /bmfstown booklearn <目标> <书id> ----
        // 学者调试：直接把一本登记的特殊书标记为"已学并装备"——读书系统
        // 重设计挂起期间，习得效果的测试通路。
        root.then(admin("booklearn")
                .then(Commands.argument("targets", EntityArgument.entities())
                        .then(Commands.argument("book", StringArgumentType.string())
                                .executes(ctx -> learnBook(
                                        ctx,
                                        EntityArgument.getEntities(ctx, "targets"),
                                        StringArgumentType.getString(ctx, "book"))))));

        // ---- /bmfstown alchorder <目标> <药水注册名> [none|long|strong|clear] ----
        // 炼金调试：给炼金术士下酿造订单（面板订单 UI 实装前的测试通路）。
        root.then(admin("alchorder")
                .then(Commands.argument("targets", EntityArgument.entities())
                        .then(Commands.argument("potion", StringArgumentType.string())
                                .then(Commands.argument("mod", StringArgumentType.word())
                                        .executes(ctx -> setAlchemyOrder(
                                                ctx,
                                                EntityArgument.getEntities(ctx, "targets"),
                                                StringArgumentType.getString(ctx, "potion"),
                                                StringArgumentType.getString(ctx, "mod")))))));

        // ---- /bmfstown mood <目标> <0-100> ----
        root.then(admin("mood")
                .then(Commands.argument("targets", EntityArgument.entities())
                        .then(Commands.argument("value", IntegerArgumentType.integer(0, Status.MAX_MOOD))
                                .executes(ctx -> setMood(
                                        ctx,
                                        EntityArgument.getEntities(ctx, "targets"),
                                        IntegerArgumentType.getInteger(ctx, "value"))))));

        // ---- /bmfstown skillxp <目标> <0-7500> ----
        // 设置目标当前职业主技能的累计经验（调试用，只动主技能条）
        root.then(admin("skillxp")
                .then(Commands.argument("targets", EntityArgument.entities())
                        .then(Commands.argument("value", IntegerArgumentType.integer(
                                        0, com.bmf.bmfstown.entity.profile.SkillTiers
                                                .floorXp(com.bmf.bmfstown.entity.profile.SkillTiers.MAX_TIER)))
                                .executes(ctx -> setSkillXp(
                                        ctx,
                                        EntityArgument.getEntities(ctx, "targets"),
                                        IntegerArgumentType.getInteger(ctx, "value"))))));

        // ---- /bmfstown reroll <目标> ----
        // 重摇目标镇民的 v0.8 偏好与性格（测试专用：建材/动物/颜色/音乐各 1/2、
        // 天气 1/3、生物 1/4、性格 7 选 1，手刷几十个镇民凑不齐组合）。
        // 抽取结果落 NBT，客户端重开面板即可看到（想法/偏好的同步时机是打开面板）。
        root.then(admin("reroll")
                .then(Commands.argument("targets", EntityArgument.entities())
                        .executes(ctx -> rerollPrefs(
                                ctx,
                                EntityArgument.getEntities(ctx, "targets")))));

        // ---- /bmfstown skin reroll <目标> | skin set <目标> <皮肤id> ----
        // 皮肤调试/管理（v0.15）：重抽或指定镇民皮肤（id 全局唯一，格式 包名/皮肤id）。
        root.then(admin("skin")
                .then(Commands.literal("reroll")
                        .then(Commands.argument("targets", EntityArgument.entities())
                                .executes(ctx -> skinReroll(
                                        ctx,
                                        EntityArgument.getEntities(ctx, "targets")))))
                .then(Commands.literal("set")
                        .then(Commands.argument("targets", EntityArgument.entities())
                                .then(Commands.argument("skin", StringArgumentType.string())
                                        .executes(ctx -> skinSet(
                                                ctx,
                                                EntityArgument.getEntities(ctx, "targets"),
                                                StringArgumentType.getString(ctx, "skin")))))));

        // ---- /bmfstown say <文字> ----
        // 台词调试命令：让最近的镇民头顶显示这句原文（验证展示链路用）。
        root.then(admin("say")
                .then(Commands.argument("text", StringArgumentType.greedyString())
                        .executes(ctx -> sayNearest(
                                ctx, StringArgumentType.getString(ctx, "text")))));

        // ---- /bmfstown seat <坐高偏移> ----
        // 坐姿调试命令（#67 实测悬空后加）：改全局坐高并立即重放视野内
        // 所有座位——乘客位置下 tick 自动跟随，不用换实体不断续坐。
        // 调到满意后把值焊死进 SeatEntity.yOffset。
        root.then(admin("seat")
                .then(Commands.argument("offset", DoubleArgumentType.doubleArg(-1.0D, 2.0D))
                        .executes(ctx -> {
                            double v = DoubleArgumentType.getDouble(ctx, "offset");
                            com.bmf.bmfstown.entity.SeatEntity.setYOffset(v);
                            net.minecraft.server.level.ServerLevel level =
                                    ctx.getSource().getLevel();
                            int n = 0;
                            for (var seat : level.getEntitiesOfClass(
                                    com.bmf.bmfstown.entity.SeatEntity.class,
                                    ctx.getSource().getEntity().getBoundingBox()
                                            .inflate(32.0D))) {
                                seat.applyOffset();
                                n++;
                            }
                            final int count = n;
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    String.format(java.util.Locale.ROOT,
                                            "Seat yOffset = %.2f（重放 %d 个座位）", v, count)),
                                    false);
                            return 1;
                        })));

        // ---- /bmfstown date ----
        // 历法调试命令：报当前公元日期（年/月/日/月相）。
        root.then(admin("date")
                .executes(ResidentCommands::showDate));

        // ---- /bmfstown timespeed <倍率> ----
        // 昼夜流速：0=冻结，1=原版，>1 加速，<1 减速——睡觉跳夜任何倍率下都可用。
        root.then(admin("timespeed")
                .then(Commands.argument("multiplier",
                                DoubleArgumentType.doubleArg(0.0,
                                        com.bmf.bmfstown.calendar.TownCalendar.MAX_SPEED))
                        .executes(ctx -> {
                            net.minecraft.server.level.ServerLevel level =
                                    ctx.getSource().getLevel();
                            double v = DoubleArgumentType.getDouble(ctx, "multiplier");
                            com.bmf.bmfstown.calendar.TownCalendar.setSpeed(level, v);
                            double shown = com.bmf.bmfstown.calendar.TownCalendar.speedOf(level);
                            ctx.getSource().sendSuccess(() -> Component.translatable(
                                    "msg.bmfstown.timespeed.set",
                                    String.format(java.util.Locale.ROOT, "%.2f", shown)), false);
                            return 1;
                        })));

        // ---- /bmfstown unlock|lock|unlocks：解锁系统调试 ----
        // 访问空间 = 城镇（用户定稿）。<城镇> 可省略 → 按玩家站立位置解析；
        // 显式给出 → 接受城镇名（忽略大小写，须唯一）或 UUID。
        root.then(admin("unlock")
                .then(Commands.argument("id", StringArgumentType.string())
                        .executes(ctx -> doUnlock(ctx.getSource(), null,
                                StringArgumentType.getString(ctx, "id"))))
                .then(Commands.argument("城镇", StringArgumentType.string())
                        .then(Commands.argument("id", StringArgumentType.string())
                                .executes(ctx -> doUnlock(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "城镇"),
                                        StringArgumentType.getString(ctx, "id"))))));
        root.then(admin("lock")
                .then(Commands.argument("id", StringArgumentType.string())
                        .executes(ctx -> doLock(ctx.getSource(), null,
                                StringArgumentType.getString(ctx, "id"))))
                .then(Commands.argument("城镇", StringArgumentType.string())
                        .then(Commands.argument("id", StringArgumentType.string())
                                .executes(ctx -> doLock(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "城镇"),
                                        StringArgumentType.getString(ctx, "id"))))));
        // ---- /bmfstown horror：恐怖线进度（只读，2026-11-25 决策 #129）----
        // 验收用：一条命令看清"锁了哪条线/写到第几格/解锁没/哪天应验"。
        root.then(admin("horror")
                .executes(ctx -> showHorror(ctx.getSource(), null))
                .then(Commands.argument("城镇", StringArgumentType.string())
                        .executes(ctx -> showHorror(ctx.getSource(),
                                StringArgumentType.getString(ctx, "城镇"))))
                // ---- /bmfstown horror debug ...：逐格推进 / 强制应验 / 重置 ----
                // 2026-11-26 用户点名：线上被"闲逛 10% × 每日 1 格"两道闸按住，
                // 逐本验收得挂机几十个游戏日。这里给一条推线通路，**只跳每日
                // 配额**，单线锁定/按线章数/解锁/应验掷日全走生产同一份代码。
                .then(Commands.literal("debug")
                        .then(Commands.literal("step")
                                .executes(ctx -> horrorStep(ctx, null))
                                .then(Commands.argument("线", StringArgumentType.word())
                                        .suggests(HORROR_LINES_SUGGEST)
                                        .executes(ctx -> horrorStep(ctx,
                                                StringArgumentType.getString(ctx, "线")))))
                        .then(Commands.literal("verify")
                                .executes(ctx -> horrorVerify(ctx, null))
                                .then(Commands.argument("线", StringArgumentType.word())
                                        .suggests(HORROR_LINES_SUGGEST)
                                        .executes(ctx -> horrorVerify(ctx,
                                                StringArgumentType.getString(ctx, "线")))))
                        .then(Commands.literal("reset")
                                .executes(ResidentCommands::horrorReset))));
        root.then(admin("unlocks")
                .executes(ctx -> doUnlocks(ctx.getSource(), null))
                .then(Commands.argument("城镇", StringArgumentType.string())
                        .executes(ctx -> doUnlocks(ctx.getSource(),
                                StringArgumentType.getString(ctx, "城镇")))));
        // ---- /bmfstown grave：死者名册（只读，2026-11-28）----
        // 验收用：看"谁死了、有碑没碑、在镇多久、一辈子干了多少"。
        // 刻碑交互（蹲下右键）还没做时，这条是唯一能确认名册写没写对的路。
        root.then(admin("grave")
                .executes(ctx -> showGrave(ctx.getSource(), null))
                .then(Commands.argument("城镇", StringArgumentType.string())
                        .executes(ctx -> showGrave(ctx.getSource(),
                                StringArgumentType.getString(ctx, "城镇")))));
        // ---- /bmfstown town add|remove|list|leave|disband ----
        // 领地权限（v0.11.1）：成员白名单。城镇按**站位**解析（沿用 unlocks
        // 的惯例）；add 走 GameProfileArgument（离线玩家名也能解析）。
        root.then(admin("town")
                .then(Commands.literal("add")
                        .then(Commands.argument("玩家", net.minecraft.commands.arguments.GameProfileArgument.gameProfile())
                                .executes(ctx -> townAdd(ctx.getSource(),
                                        net.minecraft.commands.arguments.GameProfileArgument
                                                .getGameProfiles(ctx, "玩家")))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("名字", StringArgumentType.word())
                                .executes(ctx -> townRemove(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "名字")))))
                .then(Commands.literal("list")
                        .executes(ctx -> townList(ctx.getSource())))
                .then(Commands.literal("leave")
                        .executes(ctx -> townLeave(ctx.getSource())))
                .then(Commands.literal("disband")
                        .executes(ctx -> townDisband(ctx.getSource()))));

        // ---- /bmfstown snowfall <秒> [半径] ----
        // 魔法降雪调试命令：以玩家为中心限时局部下雪（任何群系）。
        root.then(admin("snowfall")
                .then(Commands.argument("seconds", IntegerArgumentType.integer(1, 600))
                        .executes(ctx -> startSnowfall(
                                ctx, IntegerArgumentType.getInteger(ctx, "seconds"), 32))
                        .then(Commands.argument("radius", IntegerArgumentType.integer(4, 128))
                                .executes(ctx -> startSnowfall(
                                        ctx, IntegerArgumentType.getInteger(ctx, "seconds"),
                                        IntegerArgumentType.getInteger(ctx, "radius"))))));

        // ---- /bmfstown trait <目标> <特性|random> ----
        // 直接指定目标镇民的唯一特性（调试用；全部 18 项有效特性并列互斥，含仁慈/残暴/攀比）。
        // "random" = 按统一权重池重抽；id 见 lang 里 trait.bmfstown.*（如 walrus、merciful）。
        // （可用 id 列表：random 或全部 18 项有效特性）
        root.then(admin("trait")
                .then(Commands.argument("targets", EntityArgument.entities())
                        .then(Commands.argument("trait", StringArgumentType.word())
                                .executes(ctx -> setTrait(
                                        ctx,
                                        EntityArgument.getEntities(ctx, "targets"),
                                        StringArgumentType.getString(ctx, "trait"))))));

        // ---- /bmfstown brewskip ----
        // 酿酒测试加速：对准在酿的酒桶把发酵进度拉到底——BAC 按 tick 推进，
        // /time 快进不了它；下一 tick 自动完成出料（温度不满足会原地待命）。
        root.then(admin("brewskip")
                .executes(ResidentCommands::brewSkip));

        // ---- /bmfstown tavernmenu [物品] [数量|off] / list / clear ----
        // 酒吧菜单（决策 #86，2026-11-21 二次拍板）：选酒吧维护哪几种产物（饮品
        // +肉干等酿造原料通吃）、各维护几个。未配置=不维护（有什么上什么，不
        // 自行开新批次）；配置后严格按菜单（排产/在途入账/播报都只认菜单内）。
        // 物品 id 形如 brewinandchewin:mead。
        root.then(admin("tavernmenu")
                .executes(ctx -> tavernMenuList(ctx.getSource()))
                .then(Commands.literal("list")
                        .executes(ctx -> tavernMenuList(ctx.getSource())))
                .then(Commands.literal("clear")
                        .executes(ctx -> tavernMenuClear(ctx.getSource())))
                .then(Commands.argument("物品", ResourceLocationArgument.id())
                        .suggests((c, b) -> SharedSuggestionProvider.suggestResource(
                                com.bmf.bmfstown.entity.KegRecipes
                                        .all(c.getSource().getLevel()).stream()
                                        .map(r -> net.minecraft.resources.ResourceLocation
                                                .tryParse(r.resultFluidId()))
                                        .filter(java.util.Objects::nonNull)
                                        .distinct(),
                                b))
                        .executes(ctx -> tavernMenuRemove(ctx.getSource(),
                                ResourceLocationArgument.getId(ctx, "物品")))
                        .then(Commands.argument("数量", IntegerArgumentType.integer(1, 64))
                                .executes(ctx -> tavernMenuSet(ctx.getSource(),
                                        ResourceLocationArgument.getId(ctx, "物品"),
                                        IntegerArgumentType.getInteger(ctx, "数量"))))));

        dispatcher.register(root);
    }

    private static int inspectBuildings(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        var position = net.minecraft.core.BlockPos.containing(source.getPosition());
        for (Town town : TownSaveData.get(level).allTowns()) {
            if (town.dimension().equals(level.dimension().location().toString()) && town.containsEntity(position)) {
                for (String line : BuildingPerception.get(level).describe(town, level.getGameTime())) {
                    source.sendSuccess(() -> Component.literal(line), false);
                }
                return 1;
            }
        }
        source.sendFailure(Component.literal("请在城镇内查看建筑感知"));
        return 0;
    }

    private static int testSocialActivity(CommandSourceStack source, Collection<? extends Entity> targets,
                                          com.bmf.bmfstown.leisure.LeisureGoal.SocialTest test, String name) {
        if (test == com.bmf.bmfstown.leisure.LeisureGoal.SocialTest.SPAR) {
            var residents = targets.stream().filter(Resident.class::isInstance).map(Resident.class::cast).toList();
            if (residents.size() == 1) {
                Resident first = residents.getFirst();
                var candidates = residentsForSpar(source.getLevel(), first.boundTown(), first.position());
                return testSparPair(source, java.util.List.of(first), candidates);
            }
            return testSparPair(source, residents, residents);
        }
        int accepted = 0;
        for (Entity target : targets) {
            if (!(target instanceof Resident resident) || !(resident.level() instanceof ServerLevel level)) {
                source.sendFailure(Component.translatable("cmd.bmfstown.socialtest.not_resident", target.getName()));
                continue;
            }
            var result = resident.getLeisureGoal().requestSocialTest(test, level);
            String key = result.name().toLowerCase(java.util.Locale.ROOT);
            Component message = Component.translatable("cmd.bmfstown.socialtest." + key,
                    resident.getName(), name);
            switch (result) {
                case STARTED, QUEUED -> {
                    source.sendSuccess(() -> message, false);
                    accepted++;
                }
                case CONDITIONS -> {
                    source.sendFailure(message);
                    source.sendFailure(Component.translatable("cmd.bmfstown.socialtest.hint." + name));
                }
                case UNAVAILABLE, BUSY -> source.sendFailure(message);
            }
        }
        return accepted;
    }

    private static int testNearestResident(CommandSourceStack source,
                                           com.bmf.bmfstown.leisure.LeisureGoal.SocialTest test, String name) {
        var nearby = nearbyResidents(source.getLevel(), source.getPosition());
        if (test == com.bmf.bmfstown.leisure.LeisureGoal.SocialTest.SPAR) {
            ServerLevel level = source.getLevel();
            var pos = net.minecraft.core.BlockPos.containing(source.getPosition());
            String dimension = level.dimension().location().toString();
            var towns = com.bmf.bmfstown.town.TownSaveData.get(level);
            var town = towns.findOverlapping(dimension, pos, pos);
            if (town == null) {
                town = towns.allTowns().stream()
                        .filter(candidate -> candidate.dimension().equals(dimension) && candidate.containsEntity(pos))
                        .findFirst().orElse(null);
            }
            if (town == null) {
                town = nearby.stream().map(Resident::boundTown).filter(java.util.Objects::nonNull).findFirst().orElse(null);
            }
            var candidates = residentsForSpar(level, town, source.getPosition());
            return testSparPair(source, candidates, candidates);
        }
        return nearby.stream().findFirst()
                .map(resident -> testSocialActivity(source, java.util.List.of(resident), test, name))
                .orElseGet(() -> {
                    source.sendFailure(Component.translatable("cmd.bmfstown.socialtest.no_nearby"));
                    return 0;
                });
    }

    private static java.util.List<Resident> nearbyResidents(ServerLevel level, net.minecraft.world.phys.Vec3 position) {
        return level.getEntitiesOfClass(Resident.class, net.minecraft.world.phys.AABB.ofSize(position, 10, 10, 10),
                        resident -> resident.isAlive() && resident.distanceToSqr(position) <= 25)
                .stream().sorted(java.util.Comparator.comparingDouble(resident -> resident.distanceToSqr(position))).toList();
    }

    private static java.util.List<Resident> residentsForSpar(ServerLevel level, Town town,
                                                            net.minecraft.world.phys.Vec3 position) {
        var residents = new java.util.ArrayList<Resident>();
        if (town != null) {
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof Resident resident && resident.isAlive() && resident.boundTown() == town) {
                    residents.add(resident);
                }
            }
        }
        residents.sort(java.util.Comparator.comparingDouble(resident -> resident.distanceToSqr(position)));
        return residents;
    }

    private static int testSparPair(CommandSourceStack source, java.util.List<Resident> firstCandidates,
                                   java.util.List<Resident> secondCandidates) {
        for (Resident first : firstCandidates) {
            for (Resident second : secondCandidates) {
                if (com.bmf.bmfstown.leisure.LeisureGoal.requestSparTest(first, second, source.getLevel())) {
                    source.sendSuccess(() -> Component.translatable("cmd.bmfstown.socialtest.spar_pair",
                            first.getName(), second.getName()), false);
                    return 1;
                }
            }
        }
        source.sendFailure(Component.translatable("cmd.bmfstown.socialtest.hint.spar"));
        return 0;
    }

    /** 酿酒催熟：视线 5 格内对准酒桶执行 {@link KegAccess#skipFerment}。 */
    private static int brewSkip(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        net.minecraft.server.level.ServerLevel level = player.serverLevel();
        net.minecraft.world.phys.Vec3 from = player.getEyePosition();
        net.minecraft.world.phys.Vec3 to = from.add(
                player.getViewVector(1.0F).scale(5.0D));
        var hit = level.clip(new net.minecraft.world.level.ClipContext(from, to,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, player));
        if (hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) {
            ctx.getSource().sendFailure(Component.literal(
                    "请对准 5 格内正在酿的酒桶再看"));
            return 0;
        }
        var snap = com.bmf.bmfstown.entity.KegAccess.read(level, hit.getBlockPos());
        int temp = snap != null ? snap.temperature() : -1;
        String error = com.bmf.bmfstown.entity.KegAccess.skipFerment(
                level, hit.getBlockPos());
        if (error != null) {
            ctx.getSource().sendFailure(Component.literal(error));
            return 0;
        }
        String tempInfo = temp >= 0
                ? "（当前温度档 " + temp + "：3=常温，≥4=暖侧，≤2=冷侧）"
                : "";
        ctx.getSource().sendSuccess(() -> Component.literal(
                "酒桶发酵已拉到底——下一刻完成出料（窖里到账后酒保按库存判定收手）"
                        + tempInfo), false);
        return 1;
    }

    // ==========================================================
    //  酒吧菜单（决策 #86）：/bmfstown tavernmenu
    // ==========================================================

    /** {@code /bmfstown tavernmenu} / {@code list}：打印当前菜单。 */
    private static int tavernMenuList(CommandSourceStack source) {
        Town town = memberTown(source);
        if (town == null) {
            return 0;
        }
        var menu = town.tavernMenu();
        if (menu.isEmpty()) {
            source.sendSuccess(() -> Component.literal(
                    "【" + town.name() + "】菜单未配置——酒保不自行酿造，有什么上什么"
                            + "（窖里现存照常给客人上；半成品桶会接着酿完）。"
                            + "用 /bmfstown tavernmenu <物品> <数量> 配置菜单开始排产。"), false);
            return 1;
        }
        StringBuilder sb = new StringBuilder("【" + town.name() + "】菜单（"
                + menu.size() + " 项）：");
        boolean first = true;
        for (var e : menu.entrySet()) {
            if (!first) {
                sb.append("、");
            }
            first = false;
            sb.append(e.getKey()).append(" ×").append(e.getValue());
        }
        String list = sb.toString();
        source.sendSuccess(() -> Component.literal(list), false);
        return menu.size();
    }

    /** {@code /bmfstown tavernmenu <物品> <数量>}：设定/覆盖一项。 */
    private static int tavernMenuSet(CommandSourceStack source,
            ResourceLocation itemId, int target) {
        Town town = memberTown(source);
        if (town == null) {
            return 0;
        }
        town.setTavernMenuItem(itemId.toString(), target);
        com.bmf.bmfstown.town.TownSaveData.get(source.getLevel()).setDirty();
        String msg = "【" + town.name() + "】菜单已登记：" + itemId + " ×" + target
                + "（二层酒要的原料酒会自动按需补足，不占独立目标量）";
        source.sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    /** {@code /bmfstown tavernmenu <物品>}（不带数量）：移除该项。 */
    private static int tavernMenuRemove(CommandSourceStack source,
            ResourceLocation itemId) {
        Town town = memberTown(source);
        if (town == null) {
            return 0;
        }
        if (!town.removeTavernMenuItem(itemId.toString())) {
            source.sendFailure(Component.literal(
                    "菜单里没有 " + itemId + "（/bmfstown tavernmenu 看现状）"));
            return 0;
        }
        com.bmf.bmfstown.town.TownSaveData.get(source.getLevel()).setDirty();
        boolean empty = town.tavernMenu().isEmpty();
        String msg = "【" + town.name() + "】菜单已移除：" + itemId
                + (empty ? "——菜单已清空，回落不维护（有什么上什么）" : "");
        source.sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    /** {@code /bmfstown tavernmenu clear}：清空菜单 = 回落不维护。 */
    private static int tavernMenuClear(CommandSourceStack source) {
        Town town = memberTown(source);
        if (town == null) {
            return 0;
        }
        town.clearTavernMenu();
        com.bmf.bmfstown.town.TownSaveData.get(source.getLevel()).setDirty();
        source.sendSuccess(() -> Component.literal(
                "【" + town.name() + "】菜单已清空——酒保不再自行酿造，有什么上什么"), false);
        return 1;
    }

    /** 直接指定唯一特性（"random" = 按统一权重池重抽）。生效即落 NBT，重开面板可见。 */
    private static int setTrait(CommandContext<CommandSourceStack> ctx,
                                Collection<? extends Entity> targets,
                                String traitArg) {
        int changed = 0;
        for (Entity entity : targets) {
            if (!(entity instanceof Resident resident)) {
                continue;
            }
            com.bmf.bmfstown.entity.profile.TraitType trait = "random".equalsIgnoreCase(traitArg)
                    ? com.bmf.bmfstown.entity.profile.TraitType.weightedRandom(resident.getRandom())
                    : com.bmf.bmfstown.entity.profile.TraitType.byId(traitArg.toLowerCase());
            if (trait == null || !trait.isPrimary()) {
                String available = String.join("/",
                        java.util.Arrays.stream(com.bmf.bmfstown.entity.profile.TraitType.values())
                                .filter(com.bmf.bmfstown.entity.profile.TraitType::isPrimary)
                                .map(com.bmf.bmfstown.entity.profile.TraitType::id)
                                .toArray(String[]::new));
                ctx.getSource().sendFailure(Component.translatable(
                        "msg.bmfstown.command.trait_invalid", traitArg, available));
                return 0;
            }
            resident.getTraitState().setTraitForCommand(trait);
            com.bmf.bmfstown.book.SecondAuthors.observe(resident);
            changed++;
            ctx.getSource().sendSuccess(() -> Component.translatable(
                    "msg.bmfstown.command.trait_set",
                    resident.getName(), Component.translatable(trait.displayName())), false);
        }
        if (changed == 0) {
            ctx.getSource().sendFailure(Component.translatable("msg.bmfstown.command.no_resident"));
        }
        return changed;
    }


    /**
     * 设置学者写作/抄写进度（百分比）。按当前工作模式取槽（写书 → 写作槽，
     * 抄书 → 抄写槽；当前槽空则看另一个槽）——进度直接写进书的组件 NBT
     * （继承/掉落语义不变）。
     */
    private static int setBookProgress(CommandContext<CommandSourceStack> ctx,
                                       Collection<? extends Entity> targets, int percent) {
        int changed = 0;
        for (Entity entity : targets) {
            if (!(entity instanceof Resident resident)) {
                continue;
            }
            boolean copying = resident.getWorkMode() == com.bmf.bmfstown.entity.WorkMode.COPY;
            // 记住从哪个槽读的——写回必须回同一个槽！（曾因无脑写回写作槽，
            // 把抄写进度 100 塞进写作槽 + 抄写槽原地 100，双槽卡死疯狂复制）
            boolean slotIsCopy = copying;
            ItemStack wip = copying ? resident.getCopyingBook() : resident.getWritingBook();
            if (wip.isEmpty()) {
                // 当前模式槽空：看另一个槽（别让"写了半本切到抄书"这种状态卡住命令）
                slotIsCopy = !copying;
                wip = slotIsCopy ? resident.getCopyingBook() : resident.getWritingBook();
            }
            BookContent content = wip.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
            if (content == null) {
                continue; // 这位学者手里没有写作/抄写中的书
            }
            long progress = Math.round(content.target() * percent / 100.0);
            wip.set(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get(),
                    new BookContent(content.townId(), content.authors(), content.draft(),
                            progress, content.target(), content.checkpointPassed(),
                            content.annotated()));
            if (slotIsCopy) {
                resident.setCopyingBook(wip);
            } else {
                resident.setWritingBook(wip);
            }
            ctx.getSource().sendSuccess(() -> Component.literal(
                    resident.getName().getString() + " 写作进度 → " + percent + "%"), false);
            changed++;
        }
        if (changed == 0) {
            ctx.getSource().sendFailure(Component.literal(
                    "目标身上没有写作/抄写中的书（先给学者配好图书馆和原料）"));
        }
        return changed;
    }

    /**
     * 直接学会一本特殊书（调试）：标记已学 + 装备——装备已学即效果生效。
     * 书 id 必须在特殊书登记表里（如 wulun / sunzi / shanjing）。
     */
    /** 炼金调试：给炼金术士下/清酿造订单（面板订单 UI 实装前的测试通路）。 */
    private static int setAlchemyOrder(CommandContext<CommandSourceStack> ctx,
                                       Collection<? extends Entity> targets, String potionId,
                                       String mod) {
        if (!(ctx.getSource().getLevel() instanceof net.minecraft.server.level.ServerLevel level)) {
            return 0;
        }
        if ("clear".equalsIgnoreCase(mod)) {
            int changed = 0;
            for (Entity entity : targets) {
                if (entity instanceof Resident resident) {
                    resident.getJobState().setOrderItem("");
                    resident.syncClient();
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            resident.getName().getString() + " 订单已清空"), false);
                    changed++;
                }
            }
            return changed;
        }
        // 药水注册名（允许省略命名空间）
        var id = potionId.contains(":")
                ? net.minecraft.resources.ResourceLocation.parse(potionId)
                : net.minecraft.resources.ResourceLocation.withDefaultNamespace(potionId);
        var potion = net.minecraft.core.registries.BuiltInRegistries.POTION
                .getHolder(id).orElse(null);
        if (potion == null) {
            ctx.getSource().sendFailure(Component.literal(
                    "没有这个药水：" + id + "（如 minecraft:swiftness）"));
            return 0;
        }
        if (!mod.equals("none") && !mod.equals("long") && !mod.equals("strong")) {
            ctx.getSource().sendFailure(Component.literal(
                    "修饰必须是 none / long / strong"));
            return 0;
        }
        // 目录校验：该药水可酿且变体存在
        var recipe = com.bmf.bmfstown.alchemy.AlchemyCatalog.catalog(level).stream()
                .filter(r -> r.base().value() == potion.value())
                .findFirst().orElse(null);
        if (recipe == null || recipe.finalPotion(mod) == null) {
            ctx.getSource().sendFailure(Component.literal(
                    "这个药水/变体不可酿：" + id + " × " + mod));
            return 0;
        }
        String orderKey = com.bmf.bmfstown.alchemy.AlchemyCatalog.orderKey(potion, mod);
        int changed = 0;
        for (Entity entity : targets) {
            if (entity instanceof Resident resident
                    && resident.getProfession() == com.bmf.bmfstown.entity.profile.ProfessionType.ALCHEMIST
                    && resident.level() instanceof net.minecraft.server.level.ServerLevel residentLevel
                    && com.bmf.bmfstown.alchemy.AlchemyCatalog.canOrder(
                            residentLevel, resident.getIdentity().townId(), orderKey)) {
                resident.getJobState().setOrderItem(orderKey);
                resident.syncClient();
                ctx.getSource().sendSuccess(() -> Component.literal(
                        resident.getName().getString() + " 订单已设：" + orderKey), false);
                changed++;
            }
        }
        return changed;
    }

    private static int learnBook(CommandContext<CommandSourceStack> ctx,                                 Collection<? extends Entity> targets, String bookId) {
        var book = com.bmf.bmfstown.book.SpecialBookRegistry.byId(bookId);
        if (book == null) {
            ctx.getSource().sendFailure(Component.literal(
                    "登记表里没有这本书：" + bookId + "（可用：" +
                    String.join("、", com.bmf.bmfstown.book.SpecialBookRegistry.allRegistered().keySet()) + "）"));
            return 0;
        }
        int changed = 0;
        for (Entity entity : targets) {
            if (!(entity instanceof Resident resident)) {
                continue;
            }
            resident.getKnowledge().forceLearn(bookId);
            resident.syncClient();
            if (resident.level() instanceof net.minecraft.server.level.ServerLevel sl) {
                com.bmf.bmfstown.book.BookBroadcast.discovered(
                        sl, resident.getIdentity().townId(), bookId);
                com.bmf.bmfstown.book.BookBroadcast.learned(
                        sl, resident.getIdentity().townId(), resident.getName().getString(), bookId);
            }
            ctx.getSource().sendSuccess(() -> Component.literal(
                    resident.getName().getString() + " 已学会并装备《" + bookId + "》"), false);
            changed++;
        }
        return changed;
    }

    /** 设置饥饿值。 */
    private static int setHunger(CommandContext<CommandSourceStack> ctx,
                                 Collection<? extends Entity> targets,
                                 int value) {
        int changed = 0;
        for (Entity entity : targets) {
            if (!(entity instanceof Resident resident)) {
                continue;
            }
            resident.getStatus().setHunger(value);
            resident.syncClient();
            changed++;
            // 反馈：告诉执行者改成了什么（单人游戏里就是你自己看到这条）
            ctx.getSource().sendSuccess(() -> Component.translatable(
                    "msg.bmfstown.command.hunger_set",
                    resident.getName().getString(), value), false);
        }
        if (changed == 0) {
            ctx.getSource().sendFailure(Component.translatable("msg.bmfstown.command.no_resident"));
        }
        return changed;
    }

    /** 设置心情值。 */
    private static int setMood(CommandContext<CommandSourceStack> ctx,
                               Collection<? extends Entity> targets,
                               int value) {
        int changed = 0;
        for (Entity entity : targets) {
            if (!(entity instanceof Resident resident)) {
                continue;
            }
            resident.getStatus().setMood(value);
            resident.syncClient();
            changed++;
            ctx.getSource().sendSuccess(() -> Component.translatable(
                    "msg.bmfstown.command.mood_set",
                    resident.getName().getString(), value), false);
        }
        if (changed == 0) {
            ctx.getSource().sendFailure(Component.translatable("msg.bmfstown.command.no_resident"));
        }
        return changed;
    }
    /**
     * 设置目标当前职业主技能的累计经验。
     *
     * <p>走 {@code withSkillXp}（数据层已有该方法，注释里就写着"命令用"）。
     * 无职业的镇民直接跳过并提示——没有主技能条可写。
     */
    private static int setSkillXp(CommandContext<CommandSourceStack> ctx,
                                  Collection<? extends Entity> targets,
                                  int value) {
        int changed = 0;
        for (Entity entity : targets) {
            if (!(entity instanceof Resident resident)) {
                continue;
            }
            var profession = resident.getIdentity().profession();
            if (profession == null || !profession.isReal() || profession.mainSkill() == null) {
                ctx.getSource().sendFailure(Component.translatable(
                        "msg.bmfstown.command.no_profession", resident.getName().getString()));
                continue;
            }
            var skill = profession.mainSkill();
            resident.getGrowth().setSkillXp(skill, value);
            resident.syncClient();
            changed++;
            ctx.getSource().sendSuccess(() -> Component.translatable(
                    "msg.bmfstown.command.skillxp_set",
                    resident.getName().getString(),
                    Component.translatable(skill.displayName()),
                    value,
                    com.bmf.bmfstown.entity.profile.SkillTiers.levelOf(value)), false);
        }
        if (changed == 0) {
            ctx.getSource().sendFailure(Component.translatable("msg.bmfstown.command.no_resident"));
        }
        return changed;
    }

    /**
     * 重摇目标镇民的 v0.8 偏好与性格（{@code /bmfstown reroll}）。
     *
     * <p>测试专用入口——v0.8 偏好是"建材×2 / 动物 / 颜色 / 音乐各 1/2 概率 +
     * 天气 1/3 + 生物 1/4 + 性格 7 选 1"的乘法分布，想凑齐一个
     * "贪吃 + 胆小 + 讨厌僵尸"的镇民靠刷怪蛋要刷很久，reroll 一秒搞定。
     *
     * <p>只走 MoodState 的懒生成路径，不动档案其他字段（饥饿/心情/职业不动）。
     */
    /** 台词调试：最近的镇民说这句原文。 */
    private static int sayNearest(CommandContext<CommandSourceStack> ctx, String text)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        com.bmf.bmfstown.entity.Resident nearest = null;
        double best = Double.MAX_VALUE;
        for (com.bmf.bmfstown.entity.Resident resident : player.serverLevel()
                .getEntitiesOfClass(com.bmf.bmfstown.entity.Resident.class,
                        player.getBoundingBox().inflate(32))) {
            double d = resident.distanceToSqr(player);
            if (d < best) {
                best = d;
                nearest = resident;
            }
        }
        if (nearest == null) {
            ctx.getSource().sendFailure(Component.translatable(
                    "msg.bmfstown.command.no_resident"));
            return 0;
        }
        com.bmf.bmfstown.entity.Resident said = nearest;
        com.bmf.bmfstown.social.DialogEngine.sayRaw(said, text);
        ctx.getSource().sendSuccess(() -> Component.translatable(
                "msg.bmfstown.say.done", said.getName().getString(), text), false);
        return 1;
    }


    /**
     * 城镇参数解析：显式给出 → 城镇名（忽略大小写，须唯一）或 UUID；
     * 传 null → 按执行者站立位置解析（站在哪个镇就是哪个镇）。
     * 失败时已向执行者发送原因，返回 null。
     */
    // ==========================================================
    //  领地权限：成员白名单命令（v0.11.1）
    // ==========================================================

    /** 解析执行者脚下的城镇 + 校验成员身份；失败已发提示，返回 null。 */
    private static com.bmf.bmfstown.town.Town memberTown(CommandSourceStack source) {
        com.bmf.bmfstown.town.Town town = resolveTown(source, null);
        if (town == null) {
            return null;
        }
        net.minecraft.server.level.ServerPlayer player;
        try {
            player = source.getPlayerOrException();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            source.sendFailure(Component.literal("该命令需要玩家执行"));
            return null;
        }
        // 空成员表 = 未启用保护的老城镇：任何人可执行 add（首个 add 启用保护）
        if (!town.canManage(player)) {
            source.sendFailure(Component.translatable(
                    "msg.bmfstown.town.not_member", town.name()));
            return null;
        }
        return town;
    }

    private static int townAdd(CommandSourceStack source,
            java.util.Collection<com.mojang.authlib.GameProfile> profiles) {
        com.bmf.bmfstown.town.Town town = memberTown(source);
        if (town == null) {
            return 0;
        }
        var p = source.getPlayer();
        int sent = 0;
        for (var profile : profiles) if (p != null && com.bmf.bmfstown.network.TownMemberPackets.invite(p, town, profile.getId())) sent++;
        return sent;
    }

    private static int townRemove(CommandSourceStack source, String name) {
        com.bmf.bmfstown.town.Town town = memberTown(source);
        if (town == null) {
            return 0;
        }
        var ids=town.members().entrySet().stream().filter(e->e.getValue().equalsIgnoreCase(name)).toList();
        var player=source.getPlayer();
        return player!=null && ids.size()==1 && com.bmf.bmfstown.network.TownMemberPackets.remove(player,town,ids.getFirst().getKey()) ? 1 : 0;
    }

    private static int townList(CommandSourceStack source) {
        com.bmf.bmfstown.town.Town town = memberTown(source);
        if (town == null) {
            return 0;
        }
        String names = String.join("、", town.members().values());
        source.sendSuccess(() -> Component.translatable(
                "msg.bmfstown.town.list_head", town.name(),
                town.members().size(), names.isEmpty() ? "（无）" : names), false);
        return town.members().size();
    }

    private static int townLeave(CommandSourceStack source) {
        com.bmf.bmfstown.town.Town town = resolveTown(source, null);
        if (town == null) {
            return 0;
        }
        net.minecraft.server.level.ServerPlayer player;
        try {
            player = source.getPlayerOrException();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            source.sendFailure(Component.literal("该命令需要玩家执行"));
            return 0;
        }
        return com.bmf.bmfstown.network.TownMemberPackets.remove(player,town,player.getUUID()) ? 1 : 0;
    }

    private static int townDisband(CommandSourceStack source) {
        com.bmf.bmfstown.town.Town town = resolveTown(source, null);
        if (town == null) {
            return 0;
        }
        net.minecraft.server.level.ServerPlayer player;
        try {
            player = source.getPlayerOrException();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            source.sendFailure(Component.literal("该命令需要玩家执行"));
            return 0;
        }
        return com.bmf.bmfstown.network.TownMemberPackets.challenge(player, town) ? 1 : 0;
    }

    private static com.bmf.bmfstown.town.Town resolveTown(
            net.minecraft.commands.CommandSourceStack source,
            @javax.annotation.Nullable String townText) {
        net.minecraft.server.level.ServerLevel level = source.getLevel();
        var data = com.bmf.bmfstown.town.TownSaveData.get(level);
        if (townText == null) {
            net.minecraft.server.level.ServerPlayer player;
            try {
                player = source.getPlayerOrException();
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
                source.sendFailure(Component.literal("该命令需要玩家执行（或显式指定 <城镇>）"));
                return null;
            }
            var pos = player.blockPosition();
            var dimension = level.dimension().location().toString();
            Town at = data.findOverlapping(dimension, pos, pos);
            if (at == null) {
                source.sendFailure(Component.literal(
                        "你当前不在任何城镇范围内，请站进城镇或显式指定 <城镇>"));
            }
            return at;
        }
        Town byId = data.findTown(townText); // UUID 优先
        if (byId != null) {
            return byId;
        }
        var matches = data.allTowns().stream()
                .filter(t -> t.name().equalsIgnoreCase(townText)).toList();
        if (matches.size() == 1) {
            return matches.get(0);
        }
        if (matches.isEmpty()) {
            source.sendFailure(Component.literal("找不到城镇: " + townText));
        } else {
            source.sendFailure(Component.literal(
                    "存在多个同名城镇（" + matches.size() + " 个），请改用 UUID"));
        }
        return null;
    }

    /** 解锁（调试）：反馈 = 聊天公告本身；重复解锁给轻提示。 */
    private static int doUnlock(net.minecraft.commands.CommandSourceStack source,
            @javax.annotation.Nullable String townText, String id) {
        Town town = resolveTown(source, townText);
        if (town == null) {
            return 0;
        }
        net.minecraft.server.level.ServerLevel level = source.getLevel();
        if (com.bmf.bmfstown.unlock.UnlockState.get(level)
                .unlockIfNew(level, town.id(), id)) {
            return 1;
        }
        source.sendFailure(Component.literal(
                "「" + town.name() + "」已解锁过: " + id));
        return 0;
    }

    /** 重新锁定（调试）：静默操作，仅命令回显。 */
    private static int doLock(net.minecraft.commands.CommandSourceStack source,
            @javax.annotation.Nullable String townText, String id) {
        Town town = resolveTown(source, townText);
        if (town == null) {
            return 0;
        }
        net.minecraft.server.level.ServerLevel level = source.getLevel();
        boolean removed = com.bmf.bmfstown.unlock.UnlockState.get(level)
                .lock(level, town.id(), id);
        if (removed) {
            source.sendSuccess(() -> Component.literal(
                    "「" + town.name() + "」已重新锁定: " + id), false);
        } else {
            source.sendFailure(Component.literal(
                    "「" + town.name() + "」本就未解锁: " + id));
        }
        return removed ? 1 : 0;
    }

    /** 列出城镇已解锁的 id（调试）。 */
    private static int doUnlocks(net.minecraft.commands.CommandSourceStack source,
            @javax.annotation.Nullable String townText) {
        Town town = resolveTown(source, townText);
        if (town == null) {
            return 0;
        }
        var ids = com.bmf.bmfstown.unlock.UnlockState.get(source.getLevel())
                .allIds(town.id());
        source.sendSuccess(() -> Component.literal(
                "「" + town.name() + "」已解锁 " + ids.size() + " 项: "
                        + String.join(", ", ids.stream().sorted().toList())), false);
        return ids.size();
    }


    /**
     * 恐怖线进度（只读，决策 #129 验收辅助）。
     *
     * <p>报：锁线/格数/已解锁/已应验/下次应验日。刻意只读——<b>不做推线命令</b>：
     * 推线会绕开"每日配额"与"单线锁定"，玩家看到的状态就不是线上真会发生的状态。
     */
    private static int showHorror(net.minecraft.commands.CommandSourceStack source,
            @javax.annotation.Nullable String townText) {
        Town town = resolveTown(source, townText);
        if (town == null) {
            return 0;
        }
        var level = source.getLevel();
        var state = com.bmf.bmfstown.eerie.HorrorLineState.get(level);
        String locked = state.lockedLineOf(town.id());
        String lineText;
        if (locked == null) {
            lineText = "无（等下次闲逛抽到）";
        } else {
            var line = com.bmf.bmfstown.eerie.HorrorLines.byId(locked);
            int total = line == null ? 0 : line.chapters();
            lineText = locked + " 第 " + state.progressOf(town.id()) + "/" + total + " 章";
        }
        var unlocked = state.unlockedOf(town.id());
        var verified = state.verifiedOf(town.id());
        source.sendSuccess(() -> Component.literal(
                "「" + town.name() + "」恐怖线：" + lineText
                        + " | 已解锁: " + (unlocked.isEmpty() ? "无" : String.join(",", unlocked))
                        + " | 已应验: " + (verified.isEmpty() ? "无" : String.join(",", verified))), false);
        var pending = state.pendingVerifications(town.id());
        if (!pending.isEmpty()) {
            long today = level.getDayTime() / 24000L;
            StringBuilder sb = new StringBuilder("等应验：");
            pending.forEach((line, day) -> sb.append(line).append("（")
                    .append(day <= today ? "今天" : "还有 " + (day - today) + " 个游戏日")
                    .append("） "));
            source.sendSuccess(() -> Component.literal(sb.toString().trim()), false);
        }
        return 1;
    }

    // ==========================================================
    //  死者名册（/bmfstown grave，只读，2026-11-28）
    // ==========================================================

    /**
     * 打印一个镇的死者名册：谁死了、有没有碑、统计摘要。
     *
     * <p><b>为什么要这条命令</b>：刻碑交互（蹲下右键）还没做，玩家没有任何
     * 途径知道"名册里有没有人"。验收和实机调试都需要一条看得见的路。
     *
     * <p>排序：<b>待葬的排前面</b>（那是玩家要处理的事），已葬的排后面。
     */
    private static int showGrave(net.minecraft.commands.CommandSourceStack source,
            @javax.annotation.Nullable String townText) {
        Town town = resolveTown(source, townText);
        if (town == null) {
            return 0;
        }
        var level = source.getLevel();
        var data = com.bmf.bmfstown.town.GraveyardData.get(level);
        var all = data.ofTown(town.id());
        if (all.isEmpty()) {
            source.sendSuccess(() -> Component.literal(
                    "「" + town.name() + "」死者名册：还没有人。"), false);
            return 1;
        }
        // 碑文里的死亡日期要用世界历纪元（会顺带落锚），取一次给整个列表用。
        long epochDay = com.bmf.bmfstown.calendar.TownCalendar
                .get(source.getLevel()).epochDay(source.getLevel());
        var unburied = data.unburied();
        source.sendSuccess(() -> Component.literal(
                "「" + town.name() + "」死者名册 " + all.size() + " 人，待葬 "
                        + (int) all.stream().filter(g -> unburied.contains(g)).count() + " 人。"),
                false);

        // 待葬在前
        var ordered = new java.util.ArrayList<>(all);
        ordered.sort((a, b) -> Boolean.compare(unburied.contains(a), unburied.contains(b)));

        var names = com.bmf.bmfstown.chronicle.HistoryNames.get(source.getLevel());
        for (var g : ordered) {
            // 摘要正文由 GraveText 统一生成 —— 与墓碑方块右键**同一份代码**。
            // 两处各写一遍迟早会漂（命令改了排序、碑上没改），
            // 所以排序口径与字段顺序只在那里定义一次。
            var line = Component.literal(unburied.contains(g) ? "  [待葬] " : "  [已葬] ")
                    .append(com.bmf.bmfstown.town.GraveText.summary(data.forDisplay(g, names), epochDay));
            source.sendSuccess(() -> line, false);
        }
        return 1;
    }

    // ==========================================================
    //  恐怖线调试（/bmfstown horror debug step|verify|reset）
    // ==========================================================

    /**
     * 调试：推进一格（指定线则锁这条线推进）。
     *
     * <p>发现者取<b>离执行者最近的镇民</b>——和 {@code /bmfstown say} 同口径。
     * 手记要落到"发现者附近的登记图书馆书架"，所以必须有具体居民；用玩家
     * 当发现者会让作者名变成玩家名，书架上那本书就假了。
     */
    private static int horrorStep(CommandContext<CommandSourceStack> ctx,
                                  @javax.annotation.Nullable String lineId)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        if (!com.bmf.bmfstown.eerie.HorrorContent.enabled(source.getLevel())) {
            source.sendFailure(Component.translatable("gui.bmfstown.horror.disabled"));
            return 0;
        }
        ServerLevel level = source.getLevel();
        Resident finder = nearestResident(source);
        if (finder == null) {
            source.sendFailure(Component.literal("附近 32 格内没有镇民——推线需要一名居民当发现者"));
            return 0;
        }
        var state = com.bmf.bmfstown.eerie.HorrorLineState.get(level);
        java.util.UUID townId = finder.getIdentity().townId();
        if (townId == null) {
            source.sendFailure(Component.literal(
                    finder.getName().getString() + " 不属于任何城镇，无法推进恐怖线"));
            return 0;
        }
        // 先诊断，再动手：命令没反应必须说清是哪一条规则拦的
        String blocker = com.bmf.bmfstown.eerie.WanderEvents
                .debugStepBlocker(state, level, townId, lineId);
        if (blocker != null) {
            source.sendFailure(Component.literal(blocker));
            return 0;
        }
        var advance = com.bmf.bmfstown.eerie.WanderEvents.debugStep(finder, level, lineId);
        if (advance == null && lineId == null) {
            source.sendFailure(Component.literal(
                    "这次没抽到可推进的线（未解锁的线都写齐了）——可指定线名，或用 reset 重来"));
            return 0;
        }
        if (advance == null) {
            source.sendFailure(Component.literal("推进失败：" + lineId));
            return 0;
        }
        int total = advance.line().chapters();
        String tail = advance.unlockedNow()
                ? "　★ 写齐解锁，应验日 " + advance.verifyDueDay() + "（用 horror debug verify 立刻触发）"
                : "";
        source.sendSuccess(() -> Component.literal(
                "推进：" + advance.line().id() + " 第 " + advance.chapter() + "/" + total
                        + " 格（发现者 " + finder.getName().getString() + "）" + tail), false);
        return 1;
    }

    /**
     * 调试：把某条线的应验拉到今天并立刻触发（公告 + 气泡 + 效果全走生产路径）。
     *
     * <p>不给线名 = 把所有在等应验的线一起触发。
     */
    private static int horrorVerify(CommandContext<CommandSourceStack> ctx,
                                    @javax.annotation.Nullable String lineId)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        if (!com.bmf.bmfstown.eerie.HorrorContent.enabled(source.getLevel())) {
            source.sendFailure(Component.translatable("gui.bmfstown.horror.disabled"));
            return 0;
        }
        ServerLevel level = source.getLevel();
        Resident finder = nearestResident(source);
        if (finder == null) {
            source.sendFailure(Component.literal("附近 32 格内没有镇民——应验需要一名居民当报信人"));
            return 0;
        }
        java.util.UUID townId = finder.getIdentity().townId();
        if (townId == null) {
            source.sendFailure(Component.literal(
                    finder.getName().getString() + " 不属于任何城镇"));
            return 0;
        }
        if (lineId != null && com.bmf.bmfstown.eerie.HorrorLines.byId(lineId) == null) {
            source.sendFailure(Component.literal("没有登记这条故事线：" + lineId));
            return 0;
        }
        var due = com.bmf.bmfstown.eerie.WanderEvents.debugVerifyNow(finder, level, lineId);
        if (due.isEmpty()) {
            String why = lineId == null
                    ? "本镇没有任何线在等应验（先把某条线写齐）"
                    : lineId + " 不在等应验：没写齐，或已经应验过了";
            source.sendFailure(Component.literal(why));
            return 0;
        }
        String names = String.join(",", due.stream()
                .map(com.bmf.bmfstown.eerie.HorrorLines.HorrorLine::id).toList());
        source.sendSuccess(() -> Component.literal(
                "应验触发：" + names + "（效果按线声明的 effectId 执行，空 = 只发公告）"), false);
        return due.size();
    }

    /** 调试：清空本镇恐怖线状态（锁线/格数/解锁/应验），公告栏保留。 */
    private static int horrorReset(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        if (!com.bmf.bmfstown.eerie.HorrorContent.enabled(source.getLevel())) {
            source.sendFailure(Component.translatable("gui.bmfstown.horror.disabled"));
            return 0;
        }
        Resident finder = nearestResident(source);
        if (finder == null) {
            source.sendFailure(Component.literal("附近 32 格内没有镇民——按居民归属定位城镇"));
            return 0;
        }
        java.util.UUID townId = finder.getIdentity().townId();
        if (townId == null) {
            source.sendFailure(Component.literal(
                    finder.getName().getString() + " 不属于任何城镇"));
            return 0;
        }
        com.bmf.bmfstown.eerie.WanderEvents.debugReset(source.getLevel(), townId);
        source.sendSuccess(() -> Component.literal(
                "本镇恐怖线状态已清空（公告栏保留；UnlockState 里的解锁 id 不撤回，"
                        + "需要的话另用 /bmfstown lock horror_<线>）"), false);
        return 1;
    }

    /** 离执行者最近的镇民（32 格）；没有返回 null。 */
    @javax.annotation.Nullable
    private static Resident nearestResident(CommandSourceStack source) {
        Entity executor = source.getEntity();
        if (executor == null) {
            return null;
        }
        Resident nearest = null;
        double best = Double.MAX_VALUE;
        for (Resident resident : source.getLevel().getEntitiesOfClass(
                Resident.class, executor.getBoundingBox().inflate(32.0D))) {
            double d = resident.distanceToSqr(executor);
            if (d < best) {
                best = d;
                nearest = resident;
            }
        }
        return nearest;
    }

    /** 历法调试：报当前日期（"公元 3 年 5 月 12 日 · 满月"）。 */
    private static int showDate(CommandContext<CommandSourceStack> ctx) {
        net.minecraft.server.level.ServerLevel level = ctx.getSource().getLevel();
        // 走和日历方块同一个出口（TownCalendar.describeToday），措辞不漂。
        ctx.getSource().sendSuccess(
                () -> com.bmf.bmfstown.calendar.TownCalendar.describeToday(level), false);
        return 1;
    }

    /** 魔法降雪：以命令执行者脚下为中心开始。 */
    private static int startSnowfall(CommandContext<CommandSourceStack> ctx, int seconds, int radius)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        boolean ok = com.bmf.bmfstown.weather.SnowfallManager.start(
                player.serverLevel(), player.blockPosition(), radius, seconds);
        if (!ok) {
            ctx.getSource().sendFailure(Component.translatable("msg.bmfstown.snowfall.rejected"));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.translatable(
                "msg.bmfstown.snowfall.started", radius, seconds), false);
        return 1;
    }

    private static int rerollPrefs(CommandContext<CommandSourceStack> ctx,
                                   Collection<? extends Entity> targets) {
        int changed = 0;
        for (Entity entity : targets) {
            if (!(entity instanceof Resident resident)) {
                continue;
            }
            if (!(resident.level() instanceof net.minecraft.server.level.ServerLevel serverLevel)) {
                continue; // 理论上命令只在服务端执行，防御姿态
            }
            resident.getStatus().reroll(resident, serverLevel);
            resident.syncClient();
            changed++;
            ctx.getSource().sendSuccess(() -> Component.translatable(
                    "msg.bmfstown.command.reroll_done",
                    resident.getName().getString()), false);
        }
        if (changed == 0) {
            ctx.getSource().sendFailure(Component.translatable("msg.bmfstown.command.no_resident"));
        }
        return changed;
    }

    /** /bmfstown skin reroll：给每个目标镇民从目录重抽一张皮肤（目录空则报错）。 */
    private static int skinReroll(CommandContext<CommandSourceStack> ctx,
                                  Collection<? extends Entity> targets) {
        if (com.bmf.bmfstown.skin.SkinCatalog.entries().isEmpty()) {
            ctx.getSource().sendFailure(Component.translatable("msg.bmfstown.skin.catalog_empty"));
            return 0;
        }
        int changed = 0;
        for (Entity entity : targets) {
            if (!(entity instanceof Resident resident)) {
                continue;
            }
            String id = com.bmf.bmfstown.skin.SkinCatalog.randomId(resident.getRandom());
            if (id == null) {
                continue;
            }
            resident.setSkinId(id);
            ctx.getSource().sendSuccess(() -> Component.translatable(
                    "msg.bmfstown.skin.rerolled",
                    resident.getName().getString(), id), false);
            changed++;
        }
        if (changed == 0) {
            ctx.getSource().sendFailure(Component.translatable("msg.bmfstown.command.no_resident"));
        }
        return changed;
    }

    /** /bmfstown skin set：把目标镇民皮肤设为指定 id（野 id 可见拒绝，不静默）。 */
    private static int skinSet(CommandContext<CommandSourceStack> ctx,
                               Collection<? extends Entity> targets, String skinId) {
        if (com.bmf.bmfstown.skin.SkinCatalog.get(skinId) == null) {
            ctx.getSource().sendFailure(Component.translatable(
                    "msg.bmfstown.skin.invalid", skinId));
            return 0;
        }
        int changed = 0;
        for (Entity entity : targets) {
            if (!(entity instanceof Resident resident)) {
                continue;
            }
            resident.setSkinId(skinId);
            ctx.getSource().sendSuccess(() -> Component.translatable(
                    "msg.bmfstown.skin.set",
                    resident.getName().getString(), skinId), false);
            changed++;
        }
        if (changed == 0) {
            ctx.getSource().sendFailure(Component.translatable("msg.bmfstown.command.no_resident"));
        }
        return changed;
    }
}
