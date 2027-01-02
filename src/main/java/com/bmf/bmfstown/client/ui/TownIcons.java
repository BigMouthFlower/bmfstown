package com.bmf.bmfstown.client.ui;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.LifeEmote;
import com.bmf.bmfstown.entity.WorkIcon;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.leisure.LeisureIcon;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.Map;

/**
 * One client-side entry point for town icons. The same profession, behaviour or meaning
 * reuses one core artwork everywhere; the bubble frame is a separate layer.
 */
public final class TownIcons {
    public static final int CORE_SIZE = 16;
    public static final int SMALL_SIZE = 11;
    public static final int BUBBLE_WIDTH = 24;
    public static final int BUBBLE_HEIGHT = 26;
    public static final int BUBBLE_ICON_X = 4;
    public static final int BUBBLE_ICON_Y = 3;

    /** Shared categories for future town notifications. */
    public enum Notice {
        PRODUCTION("production"),
        MIGRATION("migration"),
        TRADE("trade"),
        WAR("war"),
        DANGER("danger"),
        SOCIAL("social"),
        KNOWLEDGE("knowledge"),
        CALENDAR("calendar");

        private final String key;

        Notice(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }

        public ResourceLocation icon() {
            return TownIcons.notice(this);
        }
    }

    private static final Map<String, ResourceLocation> CORES = new HashMap<>();
    private static final Map<String, ResourceLocation> SMALLS = new HashMap<>();
    private static final Map<String, Notice> NOTICES = new HashMap<>();
    private static final ResourceLocation BUBBLE_FRAME = texture("icons/bubble.png");

    static {
        for (Notice notice : Notice.values()) NOTICES.put(notice.key, notice);
    }

    private TownIcons() {}

    private static ResourceLocation texture(String path) {
        return ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "textures/gui/" + path);
    }

    /** Native 16x16 core artwork, keyed by the shared artwork name rather than a caller path. */
    public static ResourceLocation core(String key) {
        if (key == null || key.isEmpty()) return null;
        return CORES.computeIfAbsent(key, k -> texture("icons/sprites/" + k + ".png"));
    }

    /** Native 11x11 artwork, keyed by the shared small-art name. */
    public static ResourceLocation smallArt(String key) {
        if (key == null || key.isEmpty()) return null;
        return SMALLS.computeIfAbsent(key, k -> texture("icons/small/" + k + ".png"));
    }

    public static ResourceLocation bubbleFrame() {
        return BUBBLE_FRAME;
    }

    public static ResourceLocation profession(ProfessionType type) {
        return type == null || !type.isReal() ? null : core(type.getSerializedName());
    }

    public static ResourceLocation profession(String id) {
        return profession(ProfessionType.byName(id));
    }

    public static ResourceLocation small(ProfessionType type) {
        return type == null || !type.isReal() ? null : smallArt(type.getSerializedName());
    }

    public static ResourceLocation small(String id) {
        return small(ProfessionType.byName(id));
    }

    public static ResourceLocation work(WorkIcon icon) {
        if (icon == null) return null;
        return switch (icon) {
            case CRAFT -> core("worker");
            case FIREWORKS -> core("fireworksman");
            case BREW -> core("alchemist");
            case MASONRY -> core("stonemason");
            case FIND -> core("bookkeeper");
            case TAVERN -> core("tavernkeeper");
            case PATROL -> core("warrior");
            case MUSIC -> core("music");
            case SMITH -> core("blacksmith");
            case FARMING -> core("farmer");
            case COOKING -> core("chef");
        };
    }

    public static ResourceLocation leisure(LeisureIcon icon) {
        if (icon == null) return null;
        return switch (icon) {
            case WALK -> core("walk");
            case PAIR -> core("pair");
            case OUTING -> core("outing");
            case WAIT -> core("wait");
            case FIRE -> core("fire");
            case DRINK -> core("drink");
            case LOUNGE -> core("lounge");
            case READ, LEARN -> core("read");
            case STUDY -> core("study");
            case TEACH -> core("teach");
            case PLAZA -> core("plaza");
            case SPAR -> core("spar");
            case WATCH -> core("watch");
            case PET -> core("pet");
            case SHELTER -> core("shelter");
            case PREPARE -> core("prepare");
            case COLLECT -> core("collect");
            case EAT -> core("eat");
        };
    }

    public static ResourceLocation emote(LifeEmote emote) {
        if (emote == null) return null;
        return switch (emote) {
            case ADMIRE, CELEBRATE -> core("admire");
            case AGREE -> core("agree");
            case PUZZLED, AMNESIA -> core("puzzled");
            case DISPLEASED -> core("displeased");
            case THINK -> core("think");
            case FLASH -> core("attention");
        };
    }

    /** Building observation used by short-lived life gestures. */
    public static ResourceLocation observe() {
        return core("observe");
    }

    public static ResourceLocation notice(Notice notice) {
        return notice == null ? null : core(notice.key);
    }

    public static ResourceLocation notice(String id) {
        Notice notice = NOTICES.get(id);
        return notice == null ? null : notice(notice);
    }

    /** Standalone 16x16 core artwork at native resolution. */
    public static void draw(GuiGraphics g, ResourceLocation icon, int x, int y) {
        if (icon == null) return;
        g.blit(icon, x, y, 0, 0, CORE_SIZE, CORE_SIZE, CORE_SIZE, CORE_SIZE);
    }

    /** Standalone core artwork scaled to an integer square. */
    public static void draw(GuiGraphics g, ResourceLocation icon, int x, int y, int size) {
        if (icon == null || size <= 0) return;
        g.blit(icon, x, y, size, size, 0, 0, CORE_SIZE, CORE_SIZE, CORE_SIZE, CORE_SIZE);
    }

    /** Native 11x11 profession icon. */
    public static void drawSmall(GuiGraphics g, ResourceLocation icon, int x, int y) {
        if (icon == null) return;
        g.blit(icon, x, y, 0, 0, SMALL_SIZE, SMALL_SIZE, SMALL_SIZE, SMALL_SIZE);
    }

    public static void drawProfession(GuiGraphics g, ProfessionType type, int x, int y) {
        drawSmall(g, small(type), x, y);
    }

    public static void drawProfession(GuiGraphics g, String id, int x, int y) {
        drawSmall(g, small(id), x, y);
    }

    /** 24x26 bubble frame with the 16x16 core artwork at its designed (4,3) offset. */
    public static void drawBubble(GuiGraphics g, ResourceLocation icon, int x, int y, int scale) {
        if (icon == null || scale <= 0) return;
        g.blit(BUBBLE_FRAME, x, y, BUBBLE_WIDTH * scale, BUBBLE_HEIGHT * scale, 0, 0,
                BUBBLE_WIDTH, BUBBLE_HEIGHT, BUBBLE_WIDTH, BUBBLE_HEIGHT);
        g.blit(icon, x + BUBBLE_ICON_X * scale, y + BUBBLE_ICON_Y * scale,
                CORE_SIZE * scale, CORE_SIZE * scale, 0, 0,
                CORE_SIZE, CORE_SIZE, CORE_SIZE, CORE_SIZE);
    }
}
