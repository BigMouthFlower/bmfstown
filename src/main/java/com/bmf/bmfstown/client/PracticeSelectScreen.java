package com.bmf.bmfstown.client;

/** Only mentors with the book's required profession may be selected. */
public final class PracticeSelectScreen extends ResidentPicker implements com.bmf.bmfstown.client.ui.UiNavigation.LocalCloseControl {
    private String manuscriptTitle="";
    private final String manuscriptKey;
    PracticeSelectScreen manuscript(String value){manuscriptTitle=value;return this;}
    @Override String practiceTitle(){
        return manuscriptKey!=null && net.minecraft.client.resources.language.I18n.exists(manuscriptKey)
                ? net.minecraft.client.resources.language.I18n.get(manuscriptKey):manuscriptTitle;
    }
    PracticeSelectScreen(int observer, String profession, ResidentReturn previous) {
        super("gui.bmfstown.practice", observer, 4, previous, m -> {
            var def=com.bmf.bmfstown.book.SpecialBookRegistry.byId(profession);
            return def!=null && def.draft() instanceof com.bmf.bmfstown.book.BookDraft.Perk p
                    ? com.bmf.bmfstown.book.KnowledgeBooks.supports(p, com.bmf.bmfstown.entity.profile.ProfessionType.byName(m.professionId()))
                    : profession.equals(m.professionId());
        });
        var book=com.bmf.bmfstown.book.SpecialBookRegistry.byId(profession);
        manuscriptKey=book!=null && book.draft() instanceof com.bmf.bmfstown.book.BookDraft.Perk p
                ? "book.bmfstown.special."+p.perkId()+".name":null;
    }

    public static PracticeSelectScreen open(int observer, String profession) {
        return new PracticeSelectScreen(observer, profession, null);
    }
}
