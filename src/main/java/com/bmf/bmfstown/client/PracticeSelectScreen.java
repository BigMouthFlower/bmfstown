package com.bmf.bmfstown.client;

/** Only mentors with the book's required profession may be selected. */
public final class PracticeSelectScreen extends ResidentPicker {
    PracticeSelectScreen(int observer, String profession, ResidentReturn previous) {
        super("gui.bmfstown.practice", observer, 4, previous, m -> profession.equals(m.professionId()));
    }

    public static PracticeSelectScreen open(int observer, String profession) {
        return new PracticeSelectScreen(observer, profession, null);
    }
}
