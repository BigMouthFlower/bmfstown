package com.bmf.bmfstown.client.ui;

/**
 * 24x26 气泡框与 16x16 独立核心图的纯布局几何，供世界空间气泡、界面绘制与测试共同使用。
 * 布局比例只决定核心图在气泡框内的位置和大小，核心图纹理本身始终按完整 0..1 采样。
 */
public final class BubbleLayout {
    public static final int FRAME_WIDTH = TownIcons.BUBBLE_WIDTH;
    public static final int FRAME_HEIGHT = TownIcons.BUBBLE_HEIGHT;
    public static final int ICON_SIZE = TownIcons.CORE_SIZE;
    public static final int ICON_X = TownIcons.BUBBLE_ICON_X;
    public static final int ICON_Y = TownIcons.BUBBLE_ICON_Y;
    public static final float WORLD_HEIGHT = 0.5F;
    public static final float WORLD_WIDTH = WORLD_HEIGHT * FRAME_WIDTH / FRAME_HEIGHT;
    public static final float HALF_WIDTH = WORLD_WIDTH / 2F;
    public static final float FRAME_Z = 0F;
    public static final float CORE_Z = 0.002F;

    /**
     * 一个四边形的空间位置与纹理采样范围。top/bottom 使用翻转后的局部坐标，
     * 纹理 v 轴由调用方的 pose 翻转，所以顶部顶点对应 v=0、底部顶点对应 v=1。
     */
    public record Quad(float left, float top, float right, float bottom,
                       float u0, float v0, float u1, float v1) {}

    /** 气泡框整幅 24x26 填满槽位。 */
    public static Quad frameQuad() {
        return new Quad(-HALF_WIDTH, -WORLD_HEIGHT, HALF_WIDTH, 0F, 0F, 0F, 1F, 1F);
    }

    /** 核心图按 (4,3) 设计与 16x16 尺寸摆放，但独立纹理完整采样 0..1。 */
    public static Quad coreQuad() {
        float left = -HALF_WIDTH + WORLD_WIDTH * ICON_X / (float) FRAME_WIDTH;
        float right = -HALF_WIDTH + WORLD_WIDTH * (ICON_X + ICON_SIZE) / (float) FRAME_WIDTH;
        float top = -WORLD_HEIGHT + WORLD_HEIGHT * ICON_Y / (float) FRAME_HEIGHT;
        float bottom = -WORLD_HEIGHT + WORLD_HEIGHT * (ICON_Y + ICON_SIZE) / (float) FRAME_HEIGHT;
        return new Quad(left, top, right, bottom, 0F, 0F, 1F, 1F);
    }

    private BubbleLayout() {}
}
