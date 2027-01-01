package com.bmf.bmfstown.menu;

/**
 * The journal's fixed paper geometry, shared with server-safe layout regression tests.
 * This contains no screen, packet, authority, container state, or Minecraft client classes.
 */
public final class ResidentJournalGeometry {
    private ResidentJournalGeometry() {}
    public static final int WIDTH = 480, HEIGHT = 264;
    public static final int TAB_X = 438, TAB_Y = 15, TAB_STEP = 34, TAB_W = 40, TAB_H = 27;
    public static final int WORK_DX = -87, WORK_DY = 5;
    public static final int EQUIP_X = 179, EQUIP_Y = 187, BAG_X = 266, BAG_Y = 72;
    public static final int PLAYER_X = 266, PLAYER_Y = 161, HOTBAR_Y = 219;
    public static final int WIP_X = 120, COPY_X = 142, WIP_Y = 211;
    public record Rect(int x, int y, int width, int height) {
        public boolean intersects(Rect r) {
            return x < r.x + r.width && r.x < x + width && y < r.y + r.height && r.y < y + height;
        }
        public boolean contains(double px, double py) {
            return px >= x && px < x + width && py >= y && py < y + height;
        }
        public boolean insidePaper() {
            return x >= 0 && y >= 0 && width > 0 && height > 0 && x + width <= WIDTH && y + height <= HEIGHT;
        }
        public Rect translate(int dx,int dy) { return new Rect(x+dx,y+dy,width,height); }
    }
    public static final Rect EQUIP_TITLE = new Rect(178,170,76,10);
    public static final Rect BAG_TITLE = new Rect(265,56,160,10);
    public static final Rect PLAYER_TITLE = new Rect(265,143,160,10);
    // Producers use the inventory column for status and mode. The green note is a separate leaf inset.
    public static final Rect PERSONAL_MODE = new Rect(178,222,78,14);
    public static final Rect TOWN_MODE = new Rect(260,222,78,14);
    public static final Rect PERK_NOTE = new Rect(346,155,86,86);
    public static final int CONTENT_TOP = 28, CONTENT_BOTTOM = 235;
    public static final int LEDGER_ROW_HEIGHT = 16;
    public static final int LEDGER_GROUP_GAP = 9;
    public static final int LEDGER_FOOTER = 21;

    public static int ledgerCapacity(int firstRow, int bottom) {
        return Math.max(0, (bottom - firstRow) / LEDGER_ROW_HEIGHT);
    }

    public static final Rect WORK_PLAYER_TITLE = new Rect(178,155,162,10);
    public static final Rect AGE = new Rect(178,124,77,12);
    public static final Rect TRAIT = new Rect(178,141,77,12);
    public static final Rect TOWN_DAYS = new Rect(25,213,120,12);
    public static final Rect GATTACA = new Rect(178,153,78,13);
    public static final Rect PROFILE_NAME = new Rect(32,101,66,13);
    public static final Rect RENAME = new Rect(101,100,38,13);
    public static final Rect BACK = new Rect(19,233,42,12);
    public static final Rect TASK = new Rect(178,227,80,13);

    /** Include the 1px frame; real slot content has a 16x16 hit area inside it. */
    public static Rect slot(int slotX,int slotY,int page) {
        return new Rect(slotX - 1, slotY - 1, ResidentMenu.SLOT_SIZE, ResidentMenu.SLOT_SIZE)
                .translate(dx(page),dy(page));
    }
    public static int dx(int page) { return page == ResidentMenu.PAGE_WORK ? WORK_DX : 0; }
    public static int dy(int page) { return page == ResidentMenu.PAGE_WORK ? WORK_DY : 0; }
    public static Rect tab(int page) { return new Rect(TAB_X,TAB_Y+page*TAB_STEP,TAB_W,TAB_H); }
}
