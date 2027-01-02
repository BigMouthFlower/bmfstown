package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.ui.BubbleLayout;
import com.bmf.bmfstown.client.ui.TownIcons;
import com.bmf.bmfstown.entity.LifeEmote;
import com.bmf.bmfstown.entity.WorkIcon;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.leisure.LeisureIcon;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 第 16 批统一图标：从服务端资源包核对每个入口的资源存在、尺寸与透明通道，
 * 并校验映射语义。防止职业、工作、休闲、无声反应或通知分类缺图、错图或路径漂移。
 * 只依赖通用图像解码，不在测试方法签名中引用客户端渲染类型，以便专用服务端加载。
 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IconAssetTests {
    private static final ResourceLocation CAMERA =
            ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "textures/gui/town_camera.png");

    private static BufferedImage load(GameTestHelper h, ResourceLocation loc) {
        if (loc == null) {
            h.fail("icon mapping returned null");
            return null;
        }
        // Client textures are not exposed through the dedicated server's data resource manager;
        // read the mod's packaged asset directly so the test still proves it ships in the JAR/classes.
        String resource = "assets/" + loc.getNamespace() + "/" + loc.getPath();
        InputStream stream = IconAssetTests.class.getClassLoader().getResourceAsStream(resource);
        if (stream == null) {
            h.fail("missing texture resource: " + resource);
            return null;
        }
        try (InputStream in = stream) {
            BufferedImage img = ImageIO.read(in);
            if (img == null) h.fail("unreadable texture " + resource);
            return img;
        } catch (Exception e) {
            h.fail("unreadable texture " + resource + ": " + e.getMessage());
            return null;
        }
    }

    private static int alpha(BufferedImage img, int x, int y) {
        return (img.getRGB(x, y) >>> 24) & 0xFF;
    }

    private static boolean hasTransparent(BufferedImage img) {
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if (alpha(img, x, y) == 0) return true;
            }
        }
        return false;
    }

    private static boolean hasVisible(BufferedImage img) {
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if (alpha(img, x, y) > 0) return true;
            }
        }
        return false;
    }

    private static void requireArt(GameTestHelper h, ResourceLocation loc, int w, int hgt) {
        BufferedImage img = load(h, loc);
        if (img == null) return;
        h.assertTrue(img.getWidth() == w && img.getHeight() == hgt,
                "texture " + loc + " must be " + w + "x" + hgt + " but is " + img.getWidth() + "x" + img.getHeight());
        h.assertTrue(hasTransparent(img), "texture " + loc + " has no transparent pixels");
        h.assertTrue(hasVisible(img), "texture " + loc + " is fully transparent");
    }

    @GameTest(template = "fireworkstests.tiny3x3x3")
    public static void everyIconEntryHasArtwork(GameTestHelper h) {
        List<ResourceLocation> cores = new ArrayList<>();
        List<ResourceLocation> smalls = new ArrayList<>();
        int real = 0;
        for (ProfessionType type : ProfessionType.values()) {
            if (!type.isReal()) {
                h.assertTrue(TownIcons.profession(type) == null && TownIcons.small(type) == null,
                        "non-profession must not have artwork: " + type);
                continue;
            }
            real++;
            cores.add(TownIcons.profession(type));
            smalls.add(TownIcons.small(type));
            h.assertTrue(TownIcons.profession(type.getSerializedName()) != null
                    && TownIcons.profession(type.getSerializedName()).equals(TownIcons.profession(type)),
                    "profession lookup by id must match enum: " + type);
            h.assertTrue(TownIcons.small(type.getSerializedName()) != null
                    && TownIcons.small(type.getSerializedName()).equals(TownIcons.small(type)),
                    "small profession lookup by id must match enum: " + type);
        }
        h.assertTrue(real == 11, "expected 11 illustrated professions but found " + real);
        h.assertTrue(TownIcons.profession((ProfessionType) null) == null && TownIcons.profession("none") == null,
                "none profession keeps no icon");
        for (WorkIcon icon : WorkIcon.values()) cores.add(TownIcons.work(icon));
        for (LeisureIcon icon : LeisureIcon.values()) cores.add(TownIcons.leisure(icon));
        for (LifeEmote emote : LifeEmote.values()) cores.add(TownIcons.emote(emote));
        cores.add(TownIcons.observe());
        for (TownIcons.Notice notice : TownIcons.Notice.values()) {
            ResourceLocation icon = TownIcons.notice(notice);
            cores.add(icon);
            h.assertTrue(icon != null && icon.equals(TownIcons.notice(notice.key())),
                    "notice key lookup must resolve: " + notice.key());
        }
        h.assertTrue(TownIcons.notice("unknown") == null && TownIcons.notice((String) null) == null,
                "unknown notice key must not resolve");
        h.assertTrue(TownIcons.work(null) == null && TownIcons.leisure(null) == null
                && TownIcons.emote(null) == null && TownIcons.notice((TownIcons.Notice) null) == null,
                "null inputs must stay null");
        for (ResourceLocation loc : cores) requireArt(h, loc, TownIcons.CORE_SIZE, TownIcons.CORE_SIZE);
        for (ResourceLocation loc : smalls) requireArt(h, loc, TownIcons.SMALL_SIZE, TownIcons.SMALL_SIZE);
        requireArt(h, TownIcons.bubbleFrame(), TownIcons.BUBBLE_WIDTH, TownIcons.BUBBLE_HEIGHT);
        requireArt(h, CAMERA, 30, 12);
        h.succeed();
    }

    @GameTest(template = "fireworkstests.tiny3x3x3")
    public static void bubbleWindowAndCameraFramesAreOpaque(GameTestHelper h) {
        BufferedImage bubble = load(h, TownIcons.bubbleFrame());
        if (bubble != null) {
            int w = bubble.getWidth(), hgt = bubble.getHeight();
            h.assertTrue(w == TownIcons.BUBBLE_WIDTH && hgt == TownIcons.BUBBLE_HEIGHT, "bubble frame size contract");
            h.assertTrue(alpha(bubble, 0, 0) == 0 && alpha(bubble, w - 1, 0) == 0
                            && alpha(bubble, 0, hgt - 1) == 0 && alpha(bubble, w - 1, hgt - 1) == 0,
                    "bubble outer corners must stay transparent");
            for (int y = TownIcons.BUBBLE_ICON_Y; y < TownIcons.BUBBLE_ICON_Y + TownIcons.CORE_SIZE; y++) {
                for (int x = TownIcons.BUBBLE_ICON_X; x < TownIcons.BUBBLE_ICON_X + TownIcons.CORE_SIZE; x++) {
                    h.assertTrue(alpha(bubble, x, y) != 0,
                            "bubble core window must be opaque at " + x + "," + y);
                }
            }
            h.assertTrue(hasTransparent(bubble) && hasVisible(bubble), "bubble must mix frame and transparent surround");
        }
        BufferedImage camera = load(h, CAMERA);
        if (camera != null) {
            h.assertTrue(camera.getWidth() == 30 && camera.getHeight() == 12, "camera sheet must hold two 15x12 frames");
            boolean left = hasVisible(crop(camera, 0, 15)), right = hasVisible(crop(camera, 15, 15));
            h.assertTrue(left && right, "both camera frames must contain visible pixels");
        }
        h.succeed();
    }

    private static BufferedImage crop(BufferedImage src, int x0, int w) {
        return src.getSubimage(x0, 0, w, src.getHeight());
    }

    /**
     * 渲染几何回归：核心图四边形必须落在 24x26 气泡框的 (4,3) 16x16 窗口内，
     * 并且对独立核心纹理采样完整 0..1——用输出像素反查能被覆盖到的源纹理像素，
     * 若误把布局比例（4/24..20/24、3/26..19/26）当作 UV，只会命中中央约 12x11 个源像素而失败。
     */
    @GameTest(template = "fireworkstests.tiny3x3x3")
    public static void bubbleCoreSamplesFullIconWithoutCropping(GameTestHelper h) {
        BubbleLayout.Quad frame = BubbleLayout.frameQuad();
        BubbleLayout.Quad core = BubbleLayout.coreQuad();
        h.assertTrue(colorFullUv(frame), "bubble frame must sample its full 0..1 texture: " + frame);
        h.assertTrue(colorFullUv(core), "core quad UV must cover the whole standalone icon 0..1: " + core);
        h.assertTrue(Math.abs((core.u1() - core.u0()) - 1F) < 1e-6F
                        && Math.abs((core.v1() - core.v0()) - 1F) < 1e-6F,
                "core UV coverage must be exactly 1.0, not a sub-rectangle of the 24x26 frame: " + core);
        float expectedWidth = BubbleLayout.WORLD_WIDTH * BubbleLayout.ICON_SIZE / BubbleLayout.FRAME_WIDTH;
        float expectedHeight = BubbleLayout.WORLD_HEIGHT * BubbleLayout.ICON_SIZE / BubbleLayout.FRAME_HEIGHT;
        h.assertTrue(Math.abs((core.right() - core.left()) - expectedWidth) < 1e-6F
                        && Math.abs((core.bottom() - core.top()) - expectedHeight) < 1e-6F,
                "core quad size must follow (4,3,16,16) layout proportions: " + core);
        h.assertTrue(Math.abs((core.left() - frame.left()) - BubbleLayout.WORLD_WIDTH * 4F / 24F) < 1e-6F
                        && Math.abs((core.right() - frame.left()) - BubbleLayout.WORLD_WIDTH * 20F / 24F) < 1e-6F
                        && Math.abs((core.top() - frame.top()) - BubbleLayout.WORLD_HEIGHT * 3F / 26F) < 1e-6F
                        && Math.abs((core.bottom() - frame.top()) - BubbleLayout.WORLD_HEIGHT * 19F / 26F) < 1e-6F,
                "core quad must sit inside the bubble frame at the designed (4,3) offset: " + core);
        h.assertTrue(core.left() >= frame.left() && core.right() <= frame.right()
                        && core.top() >= frame.top() && core.bottom() <= frame.bottom(),
                "core quad must stay within the bubble frame bounds");
        h.assertTrue(BubbleLayout.CORE_Z > BubbleLayout.FRAME_Z,
                "core layer must render after the frame at a greater z offset");
        boolean[][] sampled = new boolean[16][16];
        int outside = 0;
        for (int gy = 0; gy < 64; gy++) {
            for (int gx = 0; gx < 64; gx++) {
                float fu = (gx + 0.5F) / 64F, fv = (gy + 0.5F) / 64F;
                float u = core.u0() + (core.u1() - core.u0()) * fu;
                float v = core.v0() + (core.v1() - core.v0()) * fv;
                if (u < 0F || u >= 1F || v < 0F || v >= 1F) {
                    outside++;
                    continue;
                }
                sampled[Math.min(15, (int) (u * 16F))][Math.min(15, (int) (v * 16F))] = true;
            }
        }
        int covered = 0;
        for (boolean[] row : sampled) {
            for (boolean hit : row) if (hit) covered++;
        }
        h.assertTrue(outside == 0, "core quad samples must stay inside the standalone texture: " + outside + " outside");
        h.assertTrue(covered == 256, "core quad must sample all 16x16 source texels but covered " + covered + "/256 (cropped)");
        h.succeed();
    }

    private static boolean colorFullUv(BubbleLayout.Quad q) {
        return q.u0() == 0F && q.v0() == 0F && q.u1() == 1F && q.v1() == 1F;
    }

    @GameTest(template = "fireworkstests.tiny3x3x3")
    public static void sharedSemanticsAndCategoryCoverage(GameTestHelper h) {
        h.assertTrue(TownIcons.work(WorkIcon.FARMING).equals(TownIcons.profession(ProfessionType.FARMER)),
                "farming work must use the farmer artwork");
        h.assertTrue(TownIcons.work(WorkIcon.COOKING).equals(TownIcons.profession(ProfessionType.CHEF)),
                "cooking work must use the chef artwork");
        h.assertTrue(TownIcons.work(WorkIcon.CRAFT).equals(TownIcons.profession(ProfessionType.WORKER))
                        && TownIcons.work(WorkIcon.FIREWORKS).equals(TownIcons.profession(ProfessionType.FIREWORKSMAN))
                        && TownIcons.work(WorkIcon.BREW).equals(TownIcons.profession(ProfessionType.ALCHEMIST))
                        && TownIcons.work(WorkIcon.MASONRY).equals(TownIcons.profession(ProfessionType.STONEMASON))
                        && TownIcons.work(WorkIcon.FIND).equals(TownIcons.profession(ProfessionType.BOOKKEEPER))
                        && TownIcons.work(WorkIcon.TAVERN).equals(TownIcons.profession(ProfessionType.TAVERNKEEP))
                        && TownIcons.work(WorkIcon.PATROL).equals(TownIcons.profession(ProfessionType.WARRIOR))
                        && TownIcons.work(WorkIcon.SMITH).equals(TownIcons.profession(ProfessionType.BLACKSMITH)),
                "work behaviours reuse their profession artwork");
        h.assertTrue(TownIcons.leisure(LeisureIcon.READ).equals(TownIcons.leisure(LeisureIcon.LEARN)),
                "reading and attending share the open book artwork");
        h.assertTrue(TownIcons.leisure(LeisureIcon.READ).getPath().endsWith("/read.png"),
                "reading artwork keeps the shared open book resource");
        Set<ResourceLocation> distinct = new HashSet<>();
        for (LeisureIcon icon : List.of(LeisureIcon.STUDY, LeisureIcon.TEACH, LeisureIcon.COLLECT, LeisureIcon.EAT,
                LeisureIcon.DRINK, LeisureIcon.PAIR, LeisureIcon.WALK, LeisureIcon.OUTING, LeisureIcon.PLAZA)) {
            h.assertTrue(distinct.add(TownIcons.leisure(icon)), "distinct leisure artwork expected for " + icon);
        }
        for (LeisureIcon icon : List.of(LeisureIcon.STUDY, LeisureIcon.TEACH)) {
            h.assertTrue(!TownIcons.leisure(icon).equals(TownIcons.profession(ProfessionType.SCHOLAR)),
                    icon + " must not reuse the scholar writing artwork");
        }
        h.assertTrue(TownIcons.emote(LifeEmote.DISPLEASED).getPath().endsWith("/displeased.png"),
                "displeased keeps the dedicated disgust artwork");
        h.assertTrue(TownIcons.emote(LifeEmote.FLASH).getPath().endsWith("/attention.png"),
                "attention flash uses the attention artwork");
        Set<ResourceLocation> emoteArt = new HashSet<>();
        for (LifeEmote emote : LifeEmote.values()) emoteArt.add(TownIcons.emote(emote));
        h.assertTrue(emoteArt.size() == 6, "six silent reaction artworks are covered: " + emoteArt.size());
        Set<ResourceLocation> notices = new HashSet<>();
        for (TownIcons.Notice notice : TownIcons.Notice.values()) {
            h.assertTrue(notices.add(TownIcons.notice(notice)), "notice categories must be distinct: " + notice.key());
        }
        h.assertTrue(notices.size() == 8, "eight shared notice categories");
        h.succeed();
    }
}
