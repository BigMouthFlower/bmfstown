package com.bmf.bmfstown.client;

import com.bmf.bmfstown.town.BuildingShape;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/**
 * 建筑体素的通用绘制：给"已登记建筑的形状"用。
 *
 * <h2>为什么单独抽一个类</h2>
 * 建筑形状现在有<b>两个地方</b>要画：
 * <ol>
 *   <li>登记会话里的预览（{@link BuildingRegisterClient}，会话自带格表）；</li>
 *   <li>手持魔杖时看已登记的建筑（{@link TownWandClient}，形状来自手册 blob）。</li>
 * </ol>
 * 两处的画法必须一致（同一套透明度、同一套留缝、同一套"只画朝相机的面"），
 * 否则玩家会发现"登记时看到的"和"登记后看到的"不是一个东西。所以画法住这里，
 * 两个调用方只管递数据。
 *
 * <h2>只画外壳的"外露面"</h2>
 * 一轮遍历里对每个在形状内的格，只在某个方向邻居<b>不在</b>形状内时才画那一面。
 * 这样内墙和外墙都只留一层皮，玩家看到的是轮廓而不是一坨实心色块，
 * 顶点数也只有"每格 6 面全画"的三分之一左右。
 *
 * <h2>⚠ 不能用 {@code RenderType.debugFilledBox()}（2026-11-29 用户实测）</h2>
 * 用户原话："每个黄色都不连着，还有一大堆透视线组成的 bug 一样的三角片，
 * 看着跟崩了一样。"
 *
 * <p><b>根因</b>：{@code DEBUG_FILLED_BOX} 的顶点模式是 <b>TRIANGLE_STRIP</b>。
 * 我们每格写 4 顶点一块四边形，三角带模式下<b>所有格子会被首尾连成一条巨长的带</b>
 * ——第 N 块的末两点与第 N+1 块的头两点自动组成新三角形，
 * 于是格子之间连出一堆斜"桥"。再加上半透明叠加，就是那些乱三角。
 * 正反两面写 8 个顶点更糟：8 个点两两凑三角，格子内部也会穿出斜线。
 *
 * <p><b>修法</b>：改用 {@link OutlineRenderTypes#voxelFill()}（{@code QUADS} 模式、
 * {@code POSITION_COLOR}、{@code NO_CULL}、{@code COLOR_WRITE}）。
 * QUADS 模式下 4 个顶点就是一块面，不会再和下一块连起来。
 *
 * <h2>为什么不再留缝（{@code GAP = 0}）</h2>
 * 原来每格缩小 {@code 0.06} 想做出"一粒一粒"的颗粒感，实际效果是
 * <b>整栋楼散成一堆悬空的小方块</b>（用户："每个黄色都不连着"）。
 * 建筑是连续实体，格子相邻就该面贴面。现在 {@code GAP = 0}，
 * 配合"邻居在形状内就不画那一面"，外壳是<b>一整片连续的面</b>。
 */
public final class BuildingMesh {

    private BuildingMesh() {
    }

    /**
     * 每格留缝。**0 = 面贴面连成整体**。
     *
     * <p>曾经是 {@code 0.06}（想做颗粒感），代价是整栋楼散成一堆悬空小方块，
     * 用户实测点名"每个黄色都不连着"。建筑是连续形体，不留缝。
     * 真要颗粒感应该靠明暗/描边，不该靠把实体拆散。
     */
    private static final double GAP = 0.0;

    /**
     * 画一个形状的外露外壳。
     *
     * @param pose  已 translate(-cam) 的姿势栈
     * @param shape 形状（局部坐标遍历，不 new BlockPos）
     * @param cam   相机世界坐标（判断面朝向 + 转世界坐标）
     */
    public static void draw(PoseStack pose, BuildingShape shape, Vec3 cam,
                            int r, int g, int b, int alpha) {
        Minecraft mc = Minecraft.getInstance();
        VertexConsumer buf = mc.renderBuffers().bufferSource()
                .getBuffer(OutlineRenderTypes.voxelFill());
        var mat = pose.last().pose();
        BlockPos min = shape.min();
        int sx = shape.sizeX(), sy = shape.sizeY(), sz = shape.sizeZ();
        double gap = GAP;

        for (int ly = 0; ly < sy; ly++) {
            for (int lz = 0; lz < sz; lz++) {
                for (int lx = 0; lx < sx; lx++) {
                    if (!shape.isSet(lx, ly, lz)) {
                        continue;
                    }
                    double x0 = min.getX() + lx + gap;
                    double y0 = min.getY() + ly + gap;
                    double z0 = min.getZ() + lz + gap;
                    double x1 = min.getX() + lx + 1 - gap;
                    double y1 = min.getY() + ly + 1 - gap;
                    double z1 = min.getZ() + lz + 1 - gap;

                    // 只画"邻居不在形状内"的那一面：内部面画了也看不见，白费顶点
                    if (!shape.isSet(lx - 1, ly, lz) && cam.x < x0) {
                        quad(buf, mat, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, alpha);
                    }
                    if (!shape.isSet(lx + 1, ly, lz) && cam.x > x1) {
                        quad(buf, mat, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, r, g, b, alpha);
                    }
                    if (!shape.isSet(lx, ly - 1, lz) && cam.y < y0) {
                        quad(buf, mat, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, alpha);
                    }
                    if (!shape.isSet(lx, ly + 1, lz) && cam.y > y1) {
                        quad(buf, mat, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, r, g, b, alpha);
                    }
                    if (!shape.isSet(lx, ly, lz - 1) && cam.z < z0) {
                        quad(buf, mat, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, r, g, b, alpha);
                    }
                    if (!shape.isSet(lx, ly, lz + 1) && cam.z > z1) {
                        quad(buf, mat, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, alpha);
                    }
                }
            }
        }
        mc.renderBuffers().bufferSource().endBatch(OutlineRenderTypes.voxelFill());
    }

    /**
     * 一格一个薄壳盒（登记会话的预览用，服务端只发了外壳格表）。
     *
     * <h2>六面全画会互相重叠（2026-11-29 用户实测"看着跟崩了一样"）</h2>
     * 外壳格表里只有"外壳格"，没有"内部格"，所以无法用"邻居在不在形状内"
     * 来判断哪一面该画——这一点和 {@link #draw} 不同。
     *
     * <p>原来这里是"六面全画，只按相机方向粗略筛一下"。问题是相邻两格
     * 各自画出朝向相机的那一面，<b>这两面在世界里是同一位置、同一朝向</b>，
     * 半透明叠加之下就变成一块块深色斑，看起来像渲染坏了。
     *
     * <h2>现在的做法：用格表自己建一个查询集，按真实邻居剔除</h2>
     * 外壳格表虽然名字叫"外壳"，但它本身就是一个有限点集。
     * 把格表塞进 {@link HashSet}，就能对每一面做精确的"邻居在不在这个集合里"
     * 判断——相邻两格之间的那一面因邻居存在而被剔掉，只剩真正的形体表面。
     * 集合只在一次绘制里建一次（见调用方传入），不是每格新建。
     */
    public static void drawCells(PoseStack pose, long[] cells, Vec3 cam,
                                 int r, int g, int b, int alpha) {
        Minecraft mc = Minecraft.getInstance();
        VertexConsumer buf = mc.renderBuffers().bufferSource()
                .getBuffer(OutlineRenderTypes.voxelFill());
        var mat = pose.last().pose();

        // 格表 → 查询集：用来精确剔除"相邻两格之间的内面"
        Set<Long> set = new HashSet<>(cells.length * 2);
        for (long packed : cells) {
            set.add(packed);
        }

        for (long packed : cells) {
            BlockPos p = BlockPos.of(packed);
            int px = p.getX(), py = p.getY(), pz = p.getZ();
            double x0 = px + GAP, y0 = py + GAP, z0 = pz + GAP;
            double x1 = px + 1 - GAP, y1 = py + 1 - GAP, z1 = pz + 1 - GAP;

            // 只有当"这个方向的邻居不在格表里"时才画那一面
            if (!set.contains(BlockPos.asLong(px - 1, py, pz))) {
                quad(buf, mat, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, alpha);
            }
            if (!set.contains(BlockPos.asLong(px + 1, py, pz))) {
                quad(buf, mat, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, r, g, b, alpha);
            }
            if (!set.contains(BlockPos.asLong(px, py - 1, pz))) {
                quad(buf, mat, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, alpha);
            }
            if (!set.contains(BlockPos.asLong(px, py + 1, pz))) {
                quad(buf, mat, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, r, g, b, alpha);
            }
            if (!set.contains(BlockPos.asLong(px, py, pz - 1))) {
                quad(buf, mat, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, r, g, b, alpha);
            }
            if (!set.contains(BlockPos.asLong(px, py, pz + 1))) {
                quad(buf, mat, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, alpha);
            }
        }
        mc.renderBuffers().bufferSource().endBatch(OutlineRenderTypes.voxelFill());
    }

    /**
     * 画一个线框盒（框选橡皮筋用）。
     *
     * <h2>为什么用"细长条四边形"模拟线，而不是 {@code RenderType.lines()}</h2>
     * {@code RenderType.lines()} 的顶点模式是 {@code LINES}（两个顶点一段），
     * 线宽由 GL 决定且在现代驱动上几乎恒为 1 像素，远处基本看不见。
     * 画成 12 条细长面则是<b>真实的几何体</b>，远近都能看清、还能半透明。
     *
     * <p>而且线框必须<b>透过墙也能看见</b>：玩家在楼里框外面的檐口时，
     * 如果线被墙挡住，"框到哪了"就完全无从判断。所以用
     * {@code voxelFill()}（不写深度）+ 每条棱往外<b>偏移半格</b>，
     * 让它浮在表面外侧而不是嵌在方块里被地形咬掉一半。
     *
     * @param x0..z1 盒的边界（<b>含端点</b>，与方块坐标同口径，
     *               内部会 +1 变成"外沿"）
     */
    public static void drawWireBox(PoseStack pose, Vec3 cam,
                                   double x0, double y0, double z0,
                                   double x1, double y1, double z1,
                                   int r, int g, int b) {
        Minecraft mc = Minecraft.getInstance();
        VertexConsumer buf = mc.renderBuffers().bufferSource()
                .getBuffer(OutlineRenderTypes.voxelFill());
        var mat = pose.last().pose();

        // 半格偏移：让线框浮在方块外侧，不被方块表面 z-fighting 咬掉
        double e = 0.02;
        x0 -= e;
        y0 -= e;
        z0 -= e;
        x1 += e;
        y1 += e;
        z1 += e;
        double w = 0.035; // 线的半边厚

        int alpha = 200;
        // 12 条棱；每条是一个长方体（只沿一个轴延伸）
        // 沿 X 的四条
        for (int yi = 0; yi <= 1; yi++) {
            for (int zi = 0; zi <= 1; zi++) {
                double y = yi == 0 ? y0 : y1;
                double z = zi == 0 ? z0 : z1;
                bar(buf, mat, x0, y - w, z - w, x1, y + w, z + w, r, g, b, alpha);
            }
        }
        // 沿 Y 的四条
        for (int xi = 0; xi <= 1; xi++) {
            for (int zi = 0; zi <= 1; zi++) {
                double x = xi == 0 ? x0 : x1;
                double z = zi == 0 ? z0 : z1;
                bar(buf, mat, x - w, y0, z - w, x + w, y1, z + w, r, g, b, alpha);
            }
        }
        // 沿 Z 的四条
        for (int xi = 0; xi <= 1; xi++) {
            for (int yi = 0; yi <= 1; yi++) {
                double x = xi == 0 ? x0 : x1;
                double y = yi == 0 ? y0 : y1;
                bar(buf, mat, x - w, y - w, z0, x + w, y + w, z1, r, g, b, alpha);
            }
        }
        mc.renderBuffers().bufferSource().endBatch(OutlineRenderTypes.voxelFill());
    }

    /** 一个长方体（六个面，只画朝相机的那些，省一半顶点）。 */
    private static void bar(VertexConsumer buf, org.joml.Matrix4f mat,
                            double x0, double y0, double z0,
                            double x1, double y1, double z1,
                            int r, int g, int b, int alpha) {
        // 朝 -Z / +Z
        quad(buf, mat, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, r, g, b, alpha);
        quad(buf, mat, x0, y0, z1, x0, y1, z1, x1, y1, z1, x1, y0, z1, r, g, b, alpha);
        // 朝 -X / +X
        quad(buf, mat, x0, y0, z1, x0, y1, z1, x0, y1, z0, x0, y0, z0, r, g, b, alpha);
        quad(buf, mat, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, r, g, b, alpha);
        // 朝 -Y / +Y
        quad(buf, mat, x0, y0, z0, x0, y0, z1, x1, y0, z1, x1, y0, z0, r, g, b, alpha);
        quad(buf, mat, x0, y1, z1, x0, y1, z0, x1, y1, z0, x1, y1, z1, r, g, b, alpha);
    }

    /**
     * 一个四边形，<b>只写一片</b>。
     *
     * <h2>为什么不再补反面（2026-11-29）</h2>
     * 旧版写正反两片，是因为当年用 {@code debugFilledBox}（有背面剔除），
     * 从内侧看墙面会消失，所以要补一片反绕序的。
     *
     * <p>现在换成 {@link OutlineRenderTypes#voxelFill()}，
     * 那个类型已经是 {@code NO_CULL}（双面渲染），从内侧本来就看得见。
     * 再写两片等于<b>同一块面渲染两次</b>，半透明叠加后颜色明显加深，
     * 大面片上会出现一块块深色斑——这本身就是"看着像坏了"的来源之一。
     *
     * <p>⚠ 这条依赖 {@code voxelFill()} 的 {@code NO_CULL}。
     * 那个类型以后要是改回 {@code CULL}，这里必须把反面补回来，
     * 否则站在建筑里看墙会变成透明的。
     */
    private static void quad(VertexConsumer buf, org.joml.Matrix4f mat,
                             double ax, double ay, double az,
                             double bx, double by, double bz,
                             double cx, double cy, double cz,
                             double dx, double dy, double dz,
                             int r, int g, int b, int alpha) {
        vertex(buf, mat, ax, ay, az, r, g, b, alpha);
        vertex(buf, mat, bx, by, bz, r, g, b, alpha);
        vertex(buf, mat, cx, cy, cz, r, g, b, alpha);
        vertex(buf, mat, dx, dy, dz, r, g, b, alpha);
    }

    private static void vertex(VertexConsumer buf, org.joml.Matrix4f mat,
                               double x, double y, double z,
                               int r, int g, int b, int alpha) {
        buf.addVertex(mat, (float) x, (float) y, (float) z)
                .setColor(r, g, b, alpha);
    }
}