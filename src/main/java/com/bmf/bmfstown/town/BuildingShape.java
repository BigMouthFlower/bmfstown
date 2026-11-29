package com.bmf.bmfstown.town;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongArrayTag;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * 一栋建筑的<b>形状</b>：包围盒 + 一个位图。
 *
 * <h2>为什么不是 AABB</h2>
 * 玩家明确要求"不能框进凹角"。L 形房子、凸出的楼梯间、带天井的院子，
 * 一旦退化成最小/最大角，凹进去的地方就会被算进建筑里，NPC 会跑到
 * 不存在的墙外面去。所以判定必须逐格。
 *
 * <h2>为什么是位图而不是坐标表</h2>
 * 一个 List&lt;BlockPos&gt; 存 32768 格要 256KB，进存档直接爆。
 * 位图按包围盒尺寸开，20×8×20 的建筑 = 3200 位 = <b>400 字节</b>；
 * 极端 64³ 也才 32KB。查询是 O(1) 位运算，比 List.contains 快几个数量级。
 *
 * <h2>位序约定</h2>
 * {@code index = ((y - minY) * dz + (z - minZ)) * dx + (x - minX)}
 * ——y 最外层、x 最内层，与 {@link BlockPos#betweenClosed} 的遍历顺序一致，
 * 顺便对缓存友好。
 */
public final class BuildingShape {

    /** 单轴最大跨度。超过就不是"一栋楼"了。 */
    public static final int MAX_AXIS = 64;

    /** 总格数上限（与扫描器同一口径）。 */
    public static final int MAX_CELLS = 32 * 32 * 32;

    private final BlockPos min;
    private final BlockPos max;
    /** 包围盒三边长度。 */
    private final int dx;
    private final int dy;
    private final int dz;
    /** 位图；长度 = ceil(dx*dy*dz / 64)。 */
    private final long[] bits;
    /** 置位数量（缓存在这里，省得每次数值一次）。 */
    private final int count;

    private BuildingShape(BlockPos min, BlockPos max, long[] bits, int count) {
        this.min = min;
        this.max = max;
        this.dx = max.getX() - min.getX() + 1;
        this.dy = max.getY() - min.getY() + 1;
        this.dz = max.getZ() - min.getZ() + 1;
        this.bits = bits;
        this.count = count;
    }

    /**
     * 由一组格子构造形状。会自己算包围盒并开位图。
     *
     * @throws IllegalArgumentException 超出 {@link #MAX_AXIS} 或 {@link #MAX_CELLS}
     */
    public static BuildingShape of(List<BlockPos> cells) {
        if (cells.isEmpty()) {
            throw new IllegalArgumentException("空形状");
        }
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos p : cells) {
            minX = Math.min(minX, p.getX());
            minY = Math.min(minY, p.getY());
            minZ = Math.min(minZ, p.getZ());
            maxX = Math.max(maxX, p.getX());
            maxY = Math.max(maxY, p.getY());
            maxZ = Math.max(maxZ, p.getZ());
        }
        int dx = maxX - minX + 1;
        int dy = maxY - minY + 1;
        int dz = maxZ - minZ + 1;
        if (dx > MAX_AXIS || dy > MAX_AXIS || dz > MAX_AXIS) {
            throw new IllegalArgumentException("跨度超限 " + dx + "x" + dy + "x" + dz);
        }
        if (cells.size() > MAX_CELLS) {
            throw new IllegalArgumentException("格数超限 " + cells.size());
        }
        BlockPos min = new BlockPos(minX, minY, minZ);
        BlockPos max = new BlockPos(maxX, maxY, maxZ);
        long[] bits = new long[(dx * dy * dz + 63) >>> 6];
        int n = 0;
        for (BlockPos p : cells) {
            int i = index(p.getX() - minX, p.getY() - minY, p.getZ() - minZ, dx, dz);
            long mask = 1L << (i & 63);
            if ((bits[i >>> 6] & mask) == 0) {
                bits[i >>> 6] |= mask;
                n++;
            }
        }
        return new BuildingShape(min, max, bits, n);
    }

    /**
     * 由位图直接构造（客户端解析手册 blob 时用）。
     *
     * <p>服务端把位图 base64 发下来，客户端不需要再扫一遍方块就能拿到
     * 精确轮廓——手持魔杖时画的就是这个形状，凹角不会被填平。
     *
     * <p>位图长度与包围盒不符（老存档 / 传输损坏）返回 null，
     * 调用方退化用包围盒画——宁可框大一点，也不能画错形状。
     */
    @Nullable
    public static BuildingShape fromBits(BlockPos min, BlockPos max, long[] bits, int count) {
        int dx = max.getX() - min.getX() + 1;
        int dy = max.getY() - min.getY() + 1;
        int dz = max.getZ() - min.getZ() + 1;
        if (dx <= 0 || dy <= 0 || dz <= 0
                || dx > MAX_AXIS || dy > MAX_AXIS || dz > MAX_AXIS) {
            return null;
        }
        if (bits == null || bits.length != ((dx * dy * dz + 63) >>> 6)) {
            return null;
        }
        // count 传 0 = "不知道，自己数"（客户端解包时就是这种情况）。
        int n = count > 0 ? count : popCount(bits);
        if (n <= 0) {
            return null; // 空位图 = 坏数据，别当成一栋空房子
        }
        return new BuildingShape(min, max, bits, n);
    }

    private static int popCount(long[] bits) {
        int n = 0;
        for (long v : bits) {
            n += Long.bitCount(v);
        }
        return n;
    }

    /**
     * base64 → 形状（客户端解析手册 blob 用 / GameTest 往返用）。
     *
     * <p>空串、非 8 倍数、长度与包围盒不符、全零——一律返回 null，
     * 由调用方退化处理。**绝不"尽量解析"**：位序错位画出的一栋假楼
     * 比不画更糟，它还会被 NPC 用来判定"你在不在里面"。
     */
    @Nullable
    public static BuildingShape fromBase64(BlockPos min, BlockPos max, String base64) {
        if (base64 == null || base64.isEmpty()) {
            return null;
        }
        byte[] raw;
        try {
            raw = java.util.Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (raw.length == 0 || raw.length % 8 != 0) {
            return null;
        }
        long[] bits = new long[raw.length / 8];
        java.nio.ByteBuffer buf = java.nio.ByteBuffer.wrap(raw);
        for (int i = 0; i < bits.length; i++) {
            bits[i] = buf.getLong();
        }
        return fromBits(min, max, bits, 0);
    }

    private static int index(int lx, int ly, int lz, int dx, int dz) {
        return (ly * dz + lz) * dx + lx;
    }

    // ==========================================================
    //  查询
    // ==========================================================

    public BlockPos min() {
        return min;
    }

    public BlockPos max() {
        return max;
    }

    /** 格数（不含空气空洞）。 */
    public int count() {
        return count;
    }

    /** 包围盒体积，用于"内部填满率"之类的展示。 */
    public int boxVolume() {
        return dx * dy * dz;
    }

    /** 包围盒三边长度（渲染遍历用，避免每次 new BlockPos 算）。 */
    public int sizeX() {
        return dx;
    }

    public int sizeY() {
        return dy;
    }

    public int sizeZ() {
        return dz;
    }

    /**
     * 局部坐标（相对 min）那一格是否属于本建筑。越界返回 false。
     *
     * <p>渲染器要遍历整个包围盒做邻居判定，用 {@link #contains(BlockPos)}
     * 每格 new 一个 BlockPos 太浪费——这条是给批量遍历用的热路径。
     */
    public boolean isSet(int lx, int ly, int lz) {
        return bitAt(lx, ly, lz);
    }

    /** 这一格是否属于本建筑。包围盒外直接 false，不做任何扫描。 */
    public boolean contains(BlockPos pos) {
        int lx = pos.getX() - min.getX();
        int ly = pos.getY() - min.getY();
        int lz = pos.getZ() - min.getZ();
        if (lx < 0 || lx >= dx || ly < 0 || ly >= dy || lz < 0 || lz >= dz) {
            return false;
        }
        int i = index(lx, ly, lz, dx, dz);
        return (bits[i >>> 6] & (1L << (i & 63))) != 0;
    }

    /** 某格（可能在包围盒外）的原始置位情况，内部使用。 */
    private boolean bitAt(int lx, int ly, int lz) {
        if (lx < 0 || lx >= dx || ly < 0 || ly >= dy || lz < 0 || lz >= dz) {
            return false;
        }
        int i = index(lx, ly, lz, dx, dz);
        return (bits[i >>> 6] & (1L << (i & 63))) != 0;
    }

    /**
     * 所有格子的世界坐标。给"数是几间""算总和"这类逻辑用，
     * 不要每帧调（会分配一个 List）。
     */
    public List<BlockPos> allCells() {
        List<BlockPos> out = new ArrayList<>(count);
        for (int ly = 0; ly < dy; ly++) {
            for (int lz = 0; lz < dz; lz++) {
                for (int lx = 0; lx < dx; lx++) {
                    if (bitAt(lx, ly, lz)) {
                        out.add(new BlockPos(min.getX() + lx,
                                min.getY() + ly, min.getZ() + lz));
                    }
                }
            }
        }
        return out;
    }

    /**
     * 只返回<b>外壳</b>格子：6 个方向上至少有一面不是本建筑的格。
     *
     * <h2>为什么渲染用外壳</h2>
     * 一栋 20×8×20 的房子内部有三千多格，全发到客户端再全画一遍，
     * 玩家只会看到一片糊住的半透明色块。只画外壳（通常几百格），
     * 玩家看到的是"建筑的轮廓"，这才是他需要确认的东西。
     */
    public List<BlockPos> shellCells() {
        List<BlockPos> out = new ArrayList<>();
        for (int ly = 0; ly < dy; ly++) {
            for (int lz = 0; lz < dz; lz++) {
                for (int lx = 0; lx < dx; lx++) {
                    if (!bitAt(lx, ly, lz)) {
                        continue;
                    }
                    if (!bitAt(lx - 1, ly, lz) || !bitAt(lx + 1, ly, lz)
                            || !bitAt(lx, ly - 1, lz) || !bitAt(lx, ly + 1, lz)
                            || !bitAt(lx, ly, lz - 1) || !bitAt(lx, ly, lz + 1)) {
                        out.add(new BlockPos(min.getX() + lx,
                                min.getY() + ly, min.getZ() + lz));
                    }
                }
            }
        }
        return out;
    }

    /** 尺寸文本，如 "20x8x20"。 */
    public String sizeText() {
        return dx + "x" + dy + "x" + dz;
    }

    /**
     * 位图 → base64（手册 blob 传输用 / GameTest 往返用）。
     *
     * <p>为什么放在这里而不是服务端的 {@code TownSaveData}：
     * 编码和解码<b>必须成对</b>，分居两个类时谁都不知道另一半长什么样，
     * 很容易改了一边忘了另一边。现在编码和解码在同一个文件里挨着，
     * 而且都能被 GameTest 直接调——用例测的是<b>生产代码</b>，
     * 不是用例里抄一遍的逻辑（抄一遍等于没测）。
     */
    public String bitsBase64() {
        java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(bits.length * 8);
        for (long v : bits) {
            buf.putLong(v);
        }
        return java.util.Base64.getEncoder().encodeToString(buf.array());
    }

    /**
     * 位图副本（网络下发用）。
     *
     * <p>返回副本而不是内部数组：调用方会把它塞进包、也可能被别的线程读，
     * 共享内部数组等于把不变性交出去。位图很小（典型 180 字节），拷一次无所谓。
     */
    public long[] rawBits() {
        return bits.clone();
    }

    // ==========================================================
    //  NBT
    // ==========================================================

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putLong("Min", min.asLong());
        tag.putLong("Max", max.asLong());
        tag.putInt("Count", count);
        tag.put("Bits", new LongArrayTag(bits));
        return tag;
    }

    /**
     * 读档。位图长度与包围盒不符（存档损坏/版本不兼容）时返回 null，
     * 由调用方跳过这栋建筑——宁可少一栋，也不能让半张位图当形状用。
     */
    @Nullable
    public static BuildingShape load(CompoundTag tag) {
        if (!tag.contains("Min") || !tag.contains("Max") || !tag.contains("Bits")) {
            return null;
        }
        BlockPos min = BlockPos.of(tag.getLong("Min"));
        BlockPos max = BlockPos.of(tag.getLong("Max"));
        int dx = max.getX() - min.getX() + 1;
        int dy = max.getY() - min.getY() + 1;
        int dz = max.getZ() - min.getZ() + 1;
        if (dx <= 0 || dy <= 0 || dz <= 0
                || dx > MAX_AXIS || dy > MAX_AXIS || dz > MAX_AXIS) {
            return null;
        }
        int need = (dx * dy * dz + 63) >>> 6;
        long[] data = tag.getLongArray("Bits");
        if (data.length != need) {
            return null; // 位图与包围盒不一致：存档结构坏了
        }
        return new BuildingShape(min, max, data, tag.getInt("Count"));
    }
}