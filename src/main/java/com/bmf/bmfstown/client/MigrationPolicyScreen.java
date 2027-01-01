package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiButton;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.network.MigrationPolicyPackets;
import com.bmf.bmfstown.network.ModNetworking;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.Items;

/** Town-wide policy edited from either copy of the chronicle. The current status is never a draft. */
public final class MigrationPolicyScreen {
    private final Minecraft minecraft=Minecraft.getInstance();
    private final net.minecraft.client.gui.Font font=minecraft.font;
    private int drag=-1;
    private static final Component title=text("title");
    private static final UiTheme PAPER=UiTheme.PAPER;
    private final ChronicleScreen parent;
    private final UUID town,window=UUID.randomUUID();
    private MigrationPolicyPackets.View current;
    private boolean opened,pending,saving,denied,draftEnabled;
    private String draft="",notice="";
    private int ticks,x,y,w,h,scroll,maxScroll,bodyTop,bodyBottom;
    private Button toggle,save;
    private EditBox limit;
    private List<FormattedCharSequence> explanation=List.of();

    static Component text(String key,Object... args){return Component.translatable("gui.bmfstown.migration_policy."+key,args);}
    MigrationPolicyScreen(ChronicleScreen parent,UUID town){
        this.parent=parent;this.town=town;
    }
    void init() {
        w=260;h=187;
        x=(parent.width-464)/2+163;y=(parent.height-284)/2+49;
        bodyTop=y+22;bodyBottom=y+146;drag=-1;
        int fw=78;
        parent.control(Button.builder(Component.translatable("gui.back"), b->onClose())
                .bounds(x+8,y+h-24,fw,18).build(com.bmf.bmfstown.client.ui.JournalArt.painter("plain")));
        save=parent.control(Button.builder(text("save"),b->submit())
                .bounds(x+w-fw-8,y+h-24,fw,18).build(com.bmf.bmfstown.client.ui.JournalArt.painter("main")));
        toggle=parent.control(Button.builder(text("off"),b->{ draftEnabled=!draftEnabled; notice=""; updateWidgets(); })
                .bounds(x+w-102,0,88,18).build(com.bmf.bmfstown.client.ui.JournalArt.painter("plain")));
        limit=parent.control(new PaperEditBox(font,x+w-102,0,88,17,text("threshold")));
        // Keep the original text instead of silently saving a truncated or out-of-range value.
        limit.setMaxLength(11); limit.setValue(draft);
        limit.setResponder(v->{draft=v;notice="";updateWidgets();});
        explanation=font.split(text("rule"),Math.max(10,w-32));
        maxScroll=Math.max(0, 99+explanation.size()*font.lineHeight-(bodyBottom-bodyTop));
        scroll=Math.clamp(scroll,0,maxScroll);
        updateWidgets();
        if(!opened){opened=true;send(MigrationPolicyPackets.OPEN);}
    }
    private void send(byte op) {
        UUID token=current==null?MigrationPolicyPackets.NONE:current.token();
        UUID revision=current==null?MigrationPolicyPackets.NONE:current.revision();
        if(op!=MigrationPolicyPackets.CLOSE) pending=true;
        int n=number();
        ModNetworking.sendToServer(new MigrationPolicyPackets.Action(op,town,window,token,revision,draftEnabled,n));
    }
    private int number(){
        if(draft.isEmpty() || draft.length()>10 || !draft.chars().allMatch(c->c>='0'&&c<='9')) return -1;
        try{return Integer.parseInt(draft);}catch(NumberFormatException ignored){return -1;}
    }
    private boolean dirty(){return current!=null && (draftEnabled!=current.enabled() || !draft.equals(Integer.toString(current.threshold())));}
    private void updateWidgets() {
        if(limit==null || save==null || toggle==null) return;
        int top=bodyTop-scroll;
        toggle.setY(top+42);limit.setY(top+65);
        boolean valid=current!=null && !denied;
        toggle.visible=valid && toggle.getY()>=bodyTop && toggle.getY()+toggle.getHeight()<=bodyBottom;
        limit.visible=valid && limit.getY()>=bodyTop && limit.getY()+limit.getHeight()<=bodyBottom;
        if(!limit.visible && parent.getFocused()==limit) parent.setFocused(null);
        toggle.active=valid && !saving; limit.setEditable(valid && !saving);
        toggle.setMessage(text(draftEnabled?"on":"off"));
        save.active=valid && !pending && dirty() && number()>=0;
    }
    private void submit(){
        if(!save.active)return;
        saving=true; send(MigrationPolicyPackets.SAVE); updateWidgets();
    }
    public static void accept(MigrationPolicyPackets.View v) {
        if(Minecraft.getInstance().screen instanceof ChronicleScreen board && board.policy()!=null && board.policy().window.equals(v.window()) && board.policy().town.equals(v.town()))
            board.policy().apply(v);
    }
    private void apply(MigrationPolicyPackets.View v){
        pending=false; saving=false;
        if(v.result()==MigrationPolicyPackets.DENIED){
            denied=true;current=null;draft="";draftEnabled=false;limit.setValue("");notice="denied";updateWidgets();return;
        }
        boolean changed=current!=null && !current.revision().equals(v.revision());
        boolean discard=changed && dirty();
        boolean reset=current==null || changed || v.result()==MigrationPolicyPackets.SAVED || v.result()==MigrationPolicyPackets.CHANGED;
        current=v;
        if(reset){draftEnabled=v.enabled();draft=Integer.toString(v.threshold());limit.setValue(draft);}
        if(v.result()==MigrationPolicyPackets.SAVED)notice="saved";
        else if(discard || v.result()==MigrationPolicyPackets.CHANGED)notice="changed";
        else if(v.result()==MigrationPolicyPackets.INVALID)notice="invalid";
        updateWidgets();
    }
    public void tick(){
        if(!denied && !pending && current!=null && ++ticks>=20){
            ticks=0;send(MigrationPolicyPackets.REFRESH);updateWidgets();
        }
    }

    public void removed(){
        if(minecraft!=null && minecraft.getConnection()!=null)send(MigrationPolicyPackets.CLOSE);
    }
    public void onClose(){parent.cancelPolicy();}

    public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){
        if(mx>=x && mx<x+w && my>=bodyTop && my<bodyBottom && maxScroll>0){
            scroll=Math.clamp(scroll-(int)Math.signum(vertical)*14,0,maxScroll);updateWidgets();return true;
        }
        return false;
    }
    public void render(GuiGraphics g,int mx,int my,float dt){
        g.renderItem(Items.OAK_SIGN.getDefaultInstance(),x+10,y+5);
        g.drawString(font,title,x+31,y+9,PAPER.title(),false);
        PAPER.rule(g,x+10,bodyTop-3,w-20);PAPER.rule(g,x+10,bodyBottom+1,w-20);
        int bx=x+13,top=bodyTop-scroll;
        if(current!=null) {
            g.enableScissor(x+7,bodyTop,x+w-6,bodyBottom);
            try {
                Component name=text("town",current.name());
                g.drawString(font,font.plainSubstrByWidth(name.getString(),w-32),bx,top+3,PAPER.ink(),false);
                g.drawString(font,text("population",current.population()),bx,top+16,PAPER.ink(),false);
                boolean permitted=current.enabled()&&current.population()<current.threshold();
                String state=!current.enabled()?"closed":permitted?"accepting":"reached";
                g.drawString(font,text("effective",text(state)),bx,top+29,permitted?PAPER.positive():PAPER.accent(),false);
                g.drawString(font,text("allow"),bx,top+47,PAPER.ink(),false);
                g.drawString(font,text("threshold"),bx,top+69,PAPER.ink(),false);
                int ly=top+89;for(var line:explanation){g.drawString(font,line,bx,ly,PAPER.muted(),false);ly+=font.lineHeight;}
            } finally{g.disableScissor();}
            if(maxScroll>0){

                com.bmf.bmfstown.client.ui.JournalArt.scroll(g,x+w-8,bar());
            }
        } else if(!denied) g.drawString(font,text("loading"),bx,bodyTop+4,PAPER.muted(),false);
        String feedback=dirty() && !denied && (notice.isEmpty() || notice.equals("saved")) ? "unsaved" : notice;
        if(current!=null && number()<0)feedback="invalid";
        if(!feedback.isEmpty())g.drawString(font,text(feedback),bx,bodyBottom+6,
                feedback.equals("saved")?PAPER.positive():PAPER.negative(),false);
    }
    void tooltip(GuiGraphics g,int mx,int my){
        int top=bodyTop-scroll,bx=x+13;
        if(current!=null && my>=Math.max(bodyTop,top+1) && my<Math.min(bodyBottom,top+13) && mx>=bx && mx<x+w-12
                && font.width(text("town",current.name()))>w-32)
            g.renderTooltip(font,Component.literal(current.name()),mx,my);
    }

    private com.bmf.bmfstown.client.ui.UiScroll bar() {
        int rh=bodyBottom-bodyTop;
        return com.bmf.bmfstown.client.ui.UiScroll.of(bodyTop,rh,rh,rh+maxScroll,scroll);
    }
    boolean press(double mx,double my,int button){
        if(button!=0 || mx<x+w-10 || mx>=x+w-2 || !bar().contains(my)) return false;
        drag=bar().grab(my); return drag(my,button);
    }
    boolean drag(double my,int button){
        if(button!=0 || drag<0)return false;
        scroll=bar().drag(my,drag);updateWidgets();return true;
    }
    void release(){drag=-1;}
}
