package com.bmf.bmfstown.client.ui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

/** Minimum intact art boards. Keep native dimensions when they already fit.
 * The expanded logical viewport includes the side margins, so the existing
 * centered layout handles letterboxing without a second origin. */
public final class ArtFit {
    private ArtFit() {}
    public interface View {
        double bmfstown$scale();
    }

    public static double fit(Screen screen, int w, int h) {
        String prefix = "com.bmf.bmfstown.client.";
        if (!screen.getClass().getName().startsWith(prefix) || w <= 0 || h <= 0)
            return 1;
        return switch (screen.getClass().getName().substring(prefix.length())) {
            case "ChronicleScreen" -> ratio(w,h,464,284);
            case "StableScreen" -> ratio(w,h,472,278);
            case "TownPhotoScreen" -> ratio(w,h,480,320);
            case "speech.LocatorScreen", "speech.SpeechHistoryScreen" -> ratio(w,h,424,270);
            case "TributeScreen", "DiplomacyScreen" -> ratio(w,h,472,282);
            case "SmithOrderScreen" -> ratio(w,h,436,292);
            case "CaravanScreen" -> ratio(w,h,444,292);
            case "MasonDecorationScreen" -> ratio(w,h,396,267);
            case "TavernMenuScreen" -> ratio(w,h,356,288);
            case "GravePickScreen" -> ratio(w,h,440,294);
            case "GraveEpitaphScreen" -> ratio(w,h,292,294);
            case "ResidentScreen", "TownProductionScreen" -> ratio(w,h,482,286);
            case "FarmManage" -> ratio(w,h,480,286);
            case "ChefManage", "BindingScreen", "PracticeSelectScreen" -> ratio(w,h,476,286);
            case "TownMemberScreen", "BuildingNameScreen", "TownHandbookScreen", "GuideScreen" -> ratio(w,h,424,270);
            case "NoticeScreen" -> ratio(w,h,432,320);
            case "ArmoryScreen", "ArmoryPicker", "BookkeeperSearchScreen", "BookkeepingDeskScreen",
                 "GuardDesk", "HousingDeskScreen", "TownProductionScreen$DraftDecision",
                 "ArmoryScreen$Confirmation", "ArmoryScreen$DraftConfirmation" -> ratio(w,h,480,280);
            default -> 1;
        };
    }

    private static double ratio(int w,int h,int minW,int minH) {
        return Math.min(1, Math.min((double)w/minW, (double)h/minH));
    }

    public static int extent(int size, double scale) { return (int)Math.ceil(size/scale - 1e-7); }
    public static double scale(Screen s) { return s instanceof View v ? v.bmfstown$scale() : 1; }
    public static double x(Screen s, double x) { return x / scale(s); }
    public static double y(Screen s, double y) { return y / scale(s); }
    public static double delta(Screen s, double delta) { return delta / scale(s); }

    // Only active during this screen's render, including its tooltips and overlays.
    public record Frame(Screen screen, GuiGraphics graphics, double scale) {}
    private static Frame active;
    public static Frame enter(Frame frame) {
        Frame previous = active;
        active = frame;
        return previous;
    }
    public static Frame current(GuiGraphics graphics) {
        return active != null && active.graphics() == graphics ? active : null;
    }
}
