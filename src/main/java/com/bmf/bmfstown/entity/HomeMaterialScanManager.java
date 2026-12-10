package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.entity.domain.Status;
import com.bmf.bmfstown.town.ScanScheduler;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.HashSet;
import java.util.Set;
import com.bmf.bmfstown.preference.PreferenceContent;

/**
 * 住宅区建材/颜色扫描（v0.8.1）。
 *
 * <h2>为什么摊派</h2>
 * 建材/颜色的每日结算原来是"以床为中心扫 9×5×9"——范围太小，玩家把
 * 客厅装修得漂漂亮亮也判定不到（实测方解石贴着放才能触发）。v0.8.1
 * 按用户决定改成<b>扫描分配的整个住宅区</b>。区的体积玩家说了算，
 * 不能保证小，所以扫描必须摊派（每 tick 限量、命中即停、按天过期）。
 *
 * <h2>调度</h2>
 * 队列、每 tick 预算、跨天丢弃、tick 去重全部交给 {@link ScanScheduler}。
 * 本类只负责两件事：<b>扫什么</b>（{@link HomeMaterialJob#advance}）
 * 和 <b>扫完怎么结算</b>（{@link HomeMaterialJob#onDone}）。
 *
 * <h2>结果回报</h2>
 * 扫描完成后逐项提交住宅内实际命中的未结算喜好；每日预算由统一解析器按喜好 ID 管理。
 * 委托镇民中途被卸载/死亡则静默丢弃结果（它当天的结算已经发生过，
 * 想法损失可接受，不值得为它保持引用）。
 */
public final class HomeMaterialScanManager {

    private static Set<String> pendingBlocks(Resident r){
        var pending=new HashSet<>(r.pendingPreferences("aesthetic"));
        pending.addAll(r.pendingPreferences("special"));
        return pending;
    }

    private HomeMaterialScanManager() {
    }

    /**
     * 委托一次"本日住宅区材质扫描"。
     *
     * <p>每日结算时由 {@code Status.settleHomeMaterials} 调用。
     * 同镇民已有未完成任务时复用；没有待奖励的方块类喜好时不提交。
     */
    public static void request(ServerLevel level, TownZone zone,
                               Resident resident, Status status) {
        HomeMaterialJob mine = ScanScheduler.find(level, HomeMaterialJob.class,
                j -> j.resident == resident);
        if (mine == null && pendingBlocks(resident).stream().anyMatch(id -> PreferenceContent.blockObservable(level,id))) {
            ScanScheduler.submit(level,
                    new HomeMaterialJob(zone, ScanScheduler.currentDay(level), resident));
            return;
        }

        // 未完成：什么都不做——结果出来时会统一结算
    }

    /**
     * 推进一个任务至多 {@code budget} 格。
     *
     * @return 实际消耗的格数（未加载区块的格子跳过但也计数，保证有进度）
     */
    private static int scanChunkOfBlocks(HomeMaterialJob job, ServerLevel level, int budget) {
        int used = 0;
        while (used < budget && !job.finished) {
            BlockPos.MutableBlockPos pos = job.cursor;
            if (level.hasChunkAt(pos)) {
                for (String id : PreferenceContent.blockMatches(level, level.getBlockState(pos))) {
                    if (job.pending.remove(id)) job.found.add(id);
                }
                if (job.pending.isEmpty()) {
                    job.finished = true;
                    return used + 1;
                }
            }
            used++;
            stepCursor(job);
        }
        return used;
    }

    /** 游标三重循环推进：x 最快，z 其次，y 最慢（水平层先扫，区块命中率高）。 */
    private static void stepCursor(HomeMaterialJob job) {
        job.cursor.setX(job.cursor.getX() + 1);
        if (job.cursor.getX() > job.maxX) {
            job.cursor.setX(job.minX);
            job.cursor.setZ(job.cursor.getZ() + 1);
            if (job.cursor.getZ() > job.maxZ) {
                job.cursor.setZ(job.minZ);
                job.cursor.setY(job.cursor.getY() + 1);
                if (job.cursor.getY() > job.maxY) {
                    job.finished = true; // 全区扫完（没找齐就是没有）
                }
            }
        }
    }

    /** 单个扫描任务：属于一个镇民，扫他自己归属的住宅区。 */
    private static final class HomeMaterialJob implements ScanScheduler.Task {
        final int day;
        final Resident resident;
        final Set<String> pending;
        final Set<String> found=new HashSet<>();
        long indexGeneration;
        final int minX, minY, minZ, maxX, maxY, maxZ;
        final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        boolean finished;

        HomeMaterialJob(TownZone zone, int day, Resident resident) {
            this.day = day;
            this.resident = resident;
            this.pending = pendingBlocks(resident);
            this.pending.removeIf(id -> !PreferenceContent.blockObservable((ServerLevel)resident.level(), id));
            this.finished = this.pending.isEmpty();
            this.indexGeneration=PreferenceContent.generation((ServerLevel)resident.level());
            this.minX = zone.min().getX();
            this.minY = zone.min().getY();
            this.minZ = zone.min().getZ();
            this.maxX = zone.max().getX();
            this.maxY = zone.max().getY();
            this.maxZ = zone.max().getZ();
            this.cursor.set(minX, minY, minZ);
        }

        @Override
        public int day() {
            return this.day;
        }

        @Override
        public int advance(ServerLevel level, int budget) {
            if (this.resident.isRemoved() || !this.resident.isAlive()) {
                this.finished=true; this.found.clear(); return 0;
            }
            // A /reload can reclassify any block already scanned. Restart this bounded job against
            // the new immutable snapshot rather than abandoning the resident's whole day.
            long gen=PreferenceContent.generation(level);
            if (this.indexGeneration!=gen) {
                this.indexGeneration=gen;
                this.found.clear();
                this.pending.clear();
                this.pending.addAll(pendingBlocks(this.resident));
                this.pending.removeIf(id->!PreferenceContent.blockObservable(level,id));
                this.cursor.set(this.minX,this.minY,this.minZ);
                this.finished=this.pending.isEmpty();
            }
            return scanChunkOfBlocks(this, level, budget);
        }

        @Override
        public boolean done() {
            return this.finished;
        }

        @Override
        public void onDone(ServerLevel level) {
            if (!this.resident.isRemoved() && this.resident.isAlive()) {
                this.found.forEach(this.resident::notePreference);
            }
        }
    }
}
