package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.leisure.OutingDestination.Kind;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** 单刻夹具：只固定目的地、回应时间、随机种子和走位；不写接受状态或参与标记。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class OutingDayTests {
    private static final String ROOM = "fireworkstests.room13x6x11";
    private static final long DAY = 8;

    @GameTest(template = ROOM)
    public static void overlappingInviterStepsAsideBeforeSpeaking(GameTestHelper h) {
        fixture(h, Kind.PLAZA, pair -> {
            Resident a = pair.a, b = pair.b;
            a.moveTo(b.position().add(.0068, 0, 0));
            h.assertTrue(!FriendOuting.faceToFace(a, b), "同一点不算面对面");
            h.assertTrue(FriendOuting.reserve(a, b, pair.level) && b.getLeisureGoal().canUse(), "预约结伴");
            var outing = (FriendOuting) a.getLeisureGoal().currentVisit();
            a.getLeisureGoal().tick();
            var step = (BlockPos) field(outing, "sidestep");
            h.assertTrue(step != null && !a.getNavigation().isDone() && a.distanceToSqr(b) < .01
                    && "MEETING".equals(field(outing, "phase").toString()), "不瞬移，先向独立落脚点寻路");
            var path = a.getNavigation().getPath();
            h.assertTrue(path != null && path.getEndNode() != null && path.getEndNode().asBlockPos().equals(step),
                    "不能把仍然重合的邻格路径当作让位成功");
            a.moveTo(step.getBottomCenter());
            a.getLeisureGoal().tick();
            h.assertTrue(FriendOuting.faceToFace(a, b) && "INVITED".equals(field(outing, "phase").toString())
                    && field(outing, "sidestep") == null, "分开后可真实邀约并释放临时位置");
            pair.assertDays(0, "刚发出邀请");
        });
    }

    @GameTest(template = ROOM)
    public static void bothMustGather(GameTestHelper h) {
        fixture(h, Kind.PLAZA, Pair::participate);
    }

    @GameTest(template = ROOM)
    public static void ordersAloneDoNotCount(GameTestHelper h) {
        fixture(h, Kind.TAVERN, Pair::participate);
    }

    @GameTest(template = ROOM)
    public static void bothMustSitAtFire(GameTestHelper h) {
        fixture(h, Kind.CAMPFIRE, Pair::participate);
    }

    @GameTest(template = ROOM)
    public static void bothMustRead(GameTestHelper h) {
        fixture(h, Kind.LIBRARY, Pair::participate);
    }

    @GameTest(template = ROOM)
    public static void walkingRequiresSharedTravelAndArrival(GameTestHelper h) {
        fixture(h, Kind.WALK, pair -> {
            pair.accept();
            for (int i = 1; i <= 32; i++) {
                pair.a.moveTo(pair.h.absolutePos(new BlockPos(1, 1, 4)).getBottomCenter().add(i * .25, 0, 0));
                pair.b.moveTo(pair.h.absolutePos(new BlockPos(2, 1, 4)).getBottomCenter().add(i * .25, 0, 0));
                pair.tick();
                if (i <= 24) pair.assertDays(0, "仍在路上");
            }
            pair.assertDays(1, "共同走完");
        });
    }

    @GameTest(template = ROOM)
    public static void jumpingToEndpointIsNotAWalk(GameTestHelper h) {
        fixture(h, Kind.WALK, pair -> {
            pair.accept();
            pair.moveBothToSpot();
            pair.tick();
            pair.assertDays(0, "没有同行过程");
        });
    }

    @GameTest(template = ROOM)
    public static void injuryWhileTravellingCancelsBoth(GameTestHelper h) {
        fixture(h, Kind.CAMPFIRE, pair -> {
            pair.accept();
            pair.a.moveTo(pair.route.spot().getBottomCenter());
            pair.tick();
            pair.assertDays(0, "单人到达");
            pair.b.hurtTime = 3;
            pair.tick();
            h.assertTrue(!pair.a.getLeisureGoal().hasCurrent() && !pair.b.getLeisureGoal().hasCurrent(),
                    "途中受伤双方均退出");
            pair.assertDays(0, "半途退出");
        });
    }

    @GameTest(template = ROOM)
    public static void blockedPathCancelsOuting(GameTestHelper h) {
        fixture(h, Kind.CAMPFIRE, pair -> {
            pair.accept();
            NavOps.blacklist(pair.a, pair.route.spot());
            pair.tick();
            h.assertTrue(!pair.a.getLeisureGoal().hasCurrent() && !pair.b.getLeisureGoal().hasCurrent(),
                    "寻路目标被拉黑后不再继续邀约");
            pair.assertDays(0, "寻路失败");
        });
    }

    @GameTest(template = ROOM)
    public static void lostBookCancelsJointReading(GameTestHelper h) {
        fixture(h, Kind.LIBRARY, pair -> {
            pair.handoff();
            pair.startAtVenue(pair.a);
            h.assertTrue(!pair.a.getMainHandItem().isEmpty(), "第一人已取书");
            var second = (LibraryReadActivity) pair.b.getLeisureGoal().currentVisit();
            var first = (LibraryReadActivity) pair.a.getLeisureGoal().currentVisit();
            h.assertTrue(!second.readingStand().equals(first.readingStand()), "同一书架分配两个不同站位");
            pair.b.moveTo(second.readingStand().getBottomCenter());
            ((Container) pair.level.getBlockEntity(pair.route.anchor())).clearContent();
            pair.tick();
            h.assertTrue(!pair.b.getLeisureGoal().hasCurrent(), "另一人无书可取");
            pair.assertDays(0, "未共同读书");
        });
    }

    @GameTest(template = ROOM)
    public static void sharingSeatsWithoutInvitationDoesNotCount(GameTestHelper h) {
        fixture(h, Kind.CAMPFIRE, pair -> {
            pair.moveBothToSpot();
            h.assertTrue(pair.route.arrive(pair.level, pair.a, pair.b), "直接进入同一处围火活动");
            pair.startAtVenue(pair.a);
            pair.startAtVenue(pair.b);
            pair.tick();
            h.assertTrue(pair.a.isPassenger() && pair.b.isPassenger(), "两人都已真实落座");
            pair.assertDays(0, "无邀约同场");
        });
    }

    @GameTest(template = ROOM)
    public static void sparAndTeachingCreditSurvivesOutingAndReload(GameTestHelper h) {
        fixture(h, Kind.CAMPFIRE, pair -> {
            var a = pair.a;
            var b = pair.b;
            var l = pair.level;
            for (var activity : Friendships.JointActivity.values()) {
                for (boolean outingFirst : List.of(false, true)) {
                    var data = reload(l, Friendships.get(l));
                    if (outingFirst) {
                        h.assertTrue(data.recordOutingDay(l, a, b, DAY), "先结伴");
                        h.assertTrue(data.bond(a.getUUID(), b.getUUID()).depth() == 6, "结伴不加分");
                    } else {
                        h.assertTrue(data.jointActivity(l, a, b, DAY, activity), "先切磋或教学");
                    }
                    data = reload(l, data);
                    if (outingFirst) {
                        h.assertTrue(data.jointActivity(l, b, a, DAY, activity), "重载后切磋或教学");
                    } else {
                        h.assertTrue(!data.recordOutingDay(l, b, a, DAY), "当天的共同活动已经计日");
                    }
                    h.assertTrue(!data.recordOutingDay(l, b, a, DAY)
                            && !data.recordOutingDay(l, b, a, DAY - 1), "同日、过期回放均无效");
                    var other = activity == Friendships.JointActivity.SPARRING
                            ? Friendships.JointActivity.TEACHING : Friendships.JointActivity.SPARRING;
                    data.jointActivity(l, a, b, DAY, other);
                    var result = data.bond(a.getUUID(), b.getUUID());
                    h.assertTrue(result.depth() == 6.5 && result.jointDays() == 1 && result.days() == 4,
                            "顺序与重载不能吞分、多加分或额外计日：" + activity + "，先结伴=" + outingFirst);
                    h.assertTrue(data.recordOutingDay(l, b, a, DAY + 1)
                            && data.bond(a.getUUID(), b.getUUID()).jointDays() == 2, "次日可再次计日");
                }
            }
        });
    }

    private static Friendships reload(ServerLevel level, Friendships data) {
        return Friendships.load(data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
    }

    private record Pair(GameTestHelper h, ServerLevel level, Resident a, Resident b, OutingDestination route) {
        void assertDays(int expected, String stage) {
            var bond = Friendships.get(level).bond(a.getUUID(), b.getUUID());
            h.assertTrue(bond.jointDays() == expected && bond.depth() == 6 && bond.days() == 4,
                    route.kind() + " / " + stage + "：" + bond);
        }

        void tick() {
            a.getLeisureGoal().tick();
            b.getLeisureGoal().tick();
        }

        void accept() {
            h.assertTrue(FriendOuting.reserve(a, b, level) && b.getLeisureGoal().canUse(), "双方预约");
            var outing = (FriendOuting) a.getLeisureGoal().currentVisit();
            a.getLeisureGoal().tick();
            h.assertTrue("INVITED".equals(field(outing, "phase").toString()), "真实发出邀请");
            field(outing, "route", route);
            field(outing, "answerAt", level.getGameTime());
            b.getRandom().setSeed(4096);
            b.getLeisureGoal().tick();
            h.assertTrue("TRAVELLING".equals(field(outing, "phase").toString()), "真实接受邀约");
            assertDays(0, "刚接受");
        }

        void moveBothToSpot() {
            a.moveTo(route.spot().getBottomCenter().add(.46, 0, 0));
            b.moveTo(route.spot().getBottomCenter().add(-.46, 0, 0));
        }

        void handoff() {
            accept();
            moveBothToSpot();
            a.getLeisureGoal().tick();
            h.assertTrue(a.getLeisureGoal().hasCurrent() && b.getLeisureGoal().hasCurrent()
                    && a.getLeisureGoal().currentVisit() != b.getLeisureGoal().currentVisit(), "到齐后交接");
            assertDays(0, "仅到齐交接");
        }

        void participate() {
            handoff();
            if (route.kind() == Kind.TAVERN) {
                tick();
                tick();
                assertDays(0, "只点单，尚未饮用");
            }
            startAtVenue(a);
            assertDays(0, "只有一人参与");
            startAtVenue(b);
            tick();
            assertDays(1, "双方实际参与");
        }

        void startAtVenue(Resident r) {
            var visit = r.getLeisureGoal().currentVisit();
            switch (route.kind()) {
                case PLAZA -> r.moveTo(((BlockPos) field(visit, "spot")).getBottomCenter());
                case CAMPFIRE -> r.moveTo(((CampfireRestActivity) visit).seatSpot().getBottomCenter());
                case TAVERN -> r.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.HONEY_BOTTLE));
                case LIBRARY -> {
                    h.assertTrue(r.getMainHandItem().isEmpty(), "到位取书前保持空手");
                    var reading = (LibraryReadActivity) visit;
                    r.moveTo(reading.readingStand().getBottomCenter());
                }
                case WALK -> throw new AssertionError();
            }
            r.getLeisureGoal().tick();
            boolean active = switch (route.kind()) {
                case PLAZA -> ((PlazaGatherActivity) visit).gatheringIn(route.zone());
                case CAMPFIRE -> r.isPassenger();
                case TAVERN -> r.isUsingItem();
                case LIBRARY -> r.getMainHandItem().is(ModItems.FINISHED_BOOK.get());
                case WALK -> false;
            };
            h.assertTrue(active, "已实际参加：" + route.kind());
        }
    }

    private static Object field(Object target, String name, Object... value) {
        try {
            var field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            if (value.length == 1) field.set(target, value[0]);
            return field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void fixture(GameTestHelper h, Kind kind, Consumer<Pair> test) {
        var l = h.getLevel();
        long time = l.getDayTime();
        float rain = l.getRainLevel(1);
        for (int x = 1; x <= 11; x++) for (int z = 1; z <= 8; z++) {
            h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            for (int y = 1; y <= 3; y++) h.setBlock(new BlockPos(x, y, z), Blocks.AIR);
        }
        var town = new Town(UUID.randomUUID(), "Outing", "GameTest", l.dimension().location().toString(),
                h.absolutePos(new BlockPos(1, 0, 1)), h.absolutePos(new BlockPos(11, 3, 8)));
        TownSaveData.get(l).add(town);
        Resident a = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 4));
        Resident b = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 4));
        try {
            l.setDayTime(DAY * 24000L + 6000);
            l.setRainLevel(0);
            for (var r : List.of(a, b)) {
                r.setNoAi(false);
                r.setOnGround(true);
                r.getIdentity().setTownId(town.id());
                r.getStatus().setMood(50);
                r.getTraitState().setTraitForCommand(null);
                r.getStatus().setAxis(PersonalityAxis.SOCIAL, 80);
            }
            var data = Friendships.get(l);
            for (long d = DAY - 4; d < DAY; d++) {
                if (d % 2 == 0) data.record(l, a, b, d, true);
                else data.record(l, b, a, d, true);
            }
            h.assertTrue(data.areFriends(a.getUUID(), b.getUUID()), "四个有效交谈日建立友谊");
            var zone = new TownZone(UUID.randomUUID(), "Outing", h.absolutePos(new BlockPos(6, 1, 2)),
                    h.absolutePos(new BlockPos(10, 1, 6)));
            BlockPos anchor = new BlockPos(9, 1, 4);
            switch (kind) {
                case PLAZA -> town.addZone(TownWandMode.PLAZA, zone);
                case CAMPFIRE -> h.setBlock(anchor, Blocks.CAMPFIRE);
                case WALK -> h.setBlock(new BlockPos(8, 1, 7), Blocks.CAMPFIRE);
                case LIBRARY -> {
                    town.addZone(TownWandMode.WORK, zone);
                    h.setBlock(anchor, Blocks.CHISELED_BOOKSHELF);
                    var shelf = (Container) l.getBlockEntity(h.absolutePos(anchor));
                    for (int i = 0; i < 2; i++) {
                        var stack = new ItemStack(ModItems.FINISHED_BOOK.get());
                        stack.set(ModDataComponents.BOOK_CONTENT.get(), BookContent.startWriting(town.id(),
                                "Test", new BookDraft.Idle(1234 + i), 1).withProgressAdded(1));
                        shelf.setItem(i, stack);
                    }
                }
                case TAVERN -> {
                    town.addZone(TownWandMode.TAVERN, zone);
                    h.setBlock(anchor, Blocks.BARREL);
                    ((Container) l.getBlockEntity(h.absolutePos(anchor))).setItem(0, new ItemStack(Items.HONEY_BOTTLE, 2));
                }
            }
            var dest = h.absolutePos(new BlockPos(10, 1, 4));
            var route = kind == Kind.WALK ? new OutingDestination(kind, null, dest, dest)
                    : OutingDestination.plan(l, a, b, kind);
            h.assertTrue(route != null, "共同目的地可达：" + kind);
            test.accept(new Pair(h, l, a, b, route));
        } finally {
            a.getLeisureGoal().stop();
            b.getLeisureGoal().stop();
            TownSaveData.get(l).remove(town.id().toString(), null);
            l.setDayTime(time);
            l.setRainLevel(rain);
        }
        h.succeed();
    }
}
