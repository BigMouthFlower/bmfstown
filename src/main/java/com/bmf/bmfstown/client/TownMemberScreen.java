package com.bmf.bmfstown.client;

import com.bmf.bmfstown.network.TownMemberPackets;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.google.gson.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/** Roster UI; all mutations and confirmation tokens belong to the server. */
public final class TownMemberScreen extends Screen implements UiNavigation.ExitChain, UiNavigation.PaperNavigation {
    final String town,mode;
    JsonObject data;
    final Screen back;
    EditBox input;
    private HandbookPaper paper;
    private String query="", draft="", selectedMember="", selectedCandidate="", confirmation="";
    private long nextRefresh;
    private TownMemberScreen(String town,String mode,JsonObject data,Screen back){
        super(Component.literal(data.get("name").getAsString()));this.town=town;this.mode=mode;this.data=data;this.back=back;
    }
    static Component tr(String key,Object...args){return Component.translatable("member.bmfstown."+key,args);}
    static Component ledger(String k,Object...args){return Component.translatable("gui.bmfstown.ledger."+k,args);}
    public static void open(String town){send(town,"list","0,0|");}
    private static Screen pendingScreen;
    private static String pendingTown, pendingAction,pendingRequest;
    private static long pendingAt;
    private static void forget(){pendingScreen=null;pendingTown=null;pendingAction=null;pendingRequest=null;}
    static void send(String town,String action,String arg){
        if(action.equals("list")||action.equals("invite")||action.equals("remove")||action.equals("challenge")){
            pendingScreen=Minecraft.getInstance().screen;pendingTown=town;pendingAction=action;
            pendingRequest=java.util.UUID.randomUUID().toString();pendingAt=net.minecraft.Util.getMillis();
            arg=TownMemberPackets.ReadingRequest.pack(pendingRequest,arg);
        }
        PacketDistributor.sendToServer(new TownMemberPackets.Action(town,action,arg));
    }
    public static void receive(TownMemberPackets.View v){
        var mc=Minecraft.getInstance();var prev=mc.screen;String requested=pendingAction;
        var json=JsonParser.parseString(v.json()).getAsJsonObject();
        if(TownMemberPackets.ReadingRequest.requiresCorrelation(v.op(),json)){
            if(pendingScreen!=prev||!v.town().equals(pendingTown)
                    ||!TownMemberPackets.ReadingRequest.matches(pendingRequest,json))return;
            forget();
        } else if(v.op().equals("confirm")){
            // Existing authorized server command supplies the server nonce but no
            // UI request token. Preserve its independent confirmation workflow.
            if(!json.has("nonce")||!json.has("name"))return;
            forget();
        }
        if(v.op().equals("closed")){
            if(json.has("request")&&!TownMemberPackets.ReadingRequest.matches(pendingRequest,json))return;
            Screen next=prev;
            while(next instanceof TownMemberScreen roster&&roster.town.equals(v.town()))next=roster.back;
            if(next!=prev)mc.setScreen(next);
            if(v.town().equals(pendingTown))forget();
            return;
        }
        json.remove("request");
        if(prev instanceof TownMemberScreen p&&p.town.equals(v.town())&&p.mode.equals("list")&&v.op().equals("list")){
            if("invite".equals(requested)||"remove".equals(requested)){
                // The mutation response has no page or filter. Refetch the actual reading place.
                p.load(p.page("members"),p.page("candidates"));return;
            }
            if(!p.data.equals(json)){
                boolean typing=p.input!=null&&p.input.isFocused();
                int caret=typing?p.input.getCursorPosition():0;
                p.data=json;p.rebuildWidgets();
                if(typing&&p.input!=null){p.setFocused(p.input);p.input.moveCursorTo(Math.min(caret,p.input.getValue().length()),false);}
            }
            return;
        }
        mc.setScreen(new TownMemberScreen(v.town(),v.op(),json,prev));
    }
    @Override public void exitAll(){
        if(mode.equals("confirm"))send(town,"cancel",data.get("nonce").getAsString());
        forget();minecraft.setScreen(null);
    }
    @Override public void onClose(){
        if(!confirmation.isEmpty()){confirmation="";rebuildWidgets();return;}
        if(mode.equals("confirm"))send(town,"cancel",data.get("nonce").getAsString());
        forget();UiNavigation.back(minecraft,back);
    }
    private int page(String side){return data.get(data.has(side+"Page")?side+"Page":"page").getAsInt();}
    private int pages(String side){return data.get(data.has(side+"Pages")?side+"Pages":"pages").getAsInt();}
    private java.util.List<JsonObject> rows(String side){
        var result=new java.util.ArrayList<JsonObject>();
        for(var e:data.getAsJsonArray(data.has(side)?side:"rows")){
            var o=e.getAsJsonObject();if(o.get("member").getAsBoolean()==side.equals("members"))result.add(o);
        }return result;
    }
    private JsonObject selected(String side){
        String target=side.equals("members")?selectedMember:selectedCandidate;
        return rows(side).stream().filter(o->o.get("id").getAsString().equals(target)).findFirst().orElse(null);
    }
    private boolean self(JsonObject row){
        return row!=null&&minecraft.player!=null&&row.get("id").getAsString().equals(minecraft.player.getUUID().toString());
    }
    private void load(int m,int n){send(town,"list",m+","+n+"|"+query);nextRefresh=net.minecraft.Util.getMillis()+5000;}
    @Override public void tick(){
        if(pendingScreen==this && pendingRequest!=null){
            if(net.minecraft.Util.getMillis()-pendingAt<10000)return;
            forget();
        }
        if(mode.equals("list")&&confirmation.isEmpty()&&
           net.minecraft.Util.getMillis()>=nextRefresh)load(page("members"),page("candidates"));
    }
    private Button btn(Component text,int x,int y,int w,String kind,Runnable r){
        return addRenderableWidget(Button.builder(text,b->r.run()).bounds(x,y,w,17).build(JournalArt.painter(kind)));
    }
    @Override protected void init(){
        paper=HandbookPaper.fit(width,height);
        String value=input==null?draft:input.getValue();input=null;
        int x=paper.left(),r=paper.right(),b=paper.body(),w=paper.column(),foot=paper.foot(),half=(w-5)/2;
        if(mode.equals("list")){
            nextRefresh=net.minecraft.Util.getMillis()+5000;
            rosterRows("members",x,b+17,!confirmation.isEmpty());
            if(!confirmation.isEmpty()){
                var target=selected("members");
                if(target==null){confirmation="";rebuildWidgets();return;}
                btn(Component.translatable("gui.cancel"),r,b+82,half,"plain",this::onClose);
                String op=confirmation;
                btn(tr(op),r+w-half,b+82,half,"danger",()->{
                    confirmation="";send(town,op,target.get("id").getAsString());rebuildWidgets();
                });
                return;
            }
            input=addRenderableWidget(new PaperEditBox(font,r,b+1,w-40,17,tr("search")));
            input.setMaxLength(80);input.setValue(value);input.setHint(tr("search"));input.setResponder(v->draft=v);
            btn(Component.translatable("gui.bmfstown.ledger.find"),r+w-38,b+1,38,"plain",this::search);
            rosterRows("candidates",r,b+24,false);
            var m=selected("members");var g=selected("candidates");
            String op=self(m)?"leave":"remove";
            var remove=btn(tr(op),x,b+126,half,"danger",()->{confirmation=op;rebuildWidgets();});
            remove.active=m!=null&&data.get("count").getAsInt()>1;
            if(data.get("count").getAsInt()==1)remove.setTooltip(Tooltip.create(tr("last")));
            btn(tr("invite"),r,b+126,half,"main",()->send(town,"invite",selectedCandidate)).active=g!=null;
            if(!data.has("formal")||data.get("formal").getAsBoolean())
                btn(tr("disband"),r+w-half,foot,half,"danger",()->send(town,"challenge",""));
            btn(Component.translatable("gui.back"),x,foot,half,"plain",this::onClose);
        }else if(mode.equals("confirm")){
            input=addRenderableWidget(new PaperEditBox(font,r,b+90,w,17,tr("type")));
            input.setMaxLength(Math.max(160,title.getString().length()));input.setValue(value);input.setHint(tr("type"));
            var ok=btn(tr("disband"),r+w-half,foot,half,"danger",()->send(town,"confirm",data.get("nonce").getAsString()+"|"+input.getValue()));
            ok.active=value.equals(title.getString());input.setResponder(v->{draft=v;ok.active=v.equals(title.getString());});
            btn(Component.translatable("gui.cancel"),r,foot,half,"plain",this::onClose);
        }else if(mode.equals("invited")){
            btn(tr("accept"),r,b+101,half,"main",()->{send(town,"accept",data.get("nonce").getAsString());onClose();});
            btn(tr("reject"),r+w-half,b+101,half,"plain",()->{send(town,"reject",data.get("nonce").getAsString());onClose();});
        }
    }
    private void search(){query=input.getValue();selectedMember=selectedCandidate="";load(0,0);}
    private void rosterRows(String side,int x,int y,boolean readOnly){
        boolean left=side.equals("members");int w=paper.column(),i=0;
        for(var row:rows(side)){
            String id=row.get("id").getAsString(),name=row.get("name").getAsString();
            boolean picked=id.equals(left?selectedMember:selectedCandidate);
            int yy=y+i++*19;
            if(readOnly)continue;
            var button=addRenderableWidget(new Button(x,yy,w,17,Component.literal(name),b->{
                if(left)selectedMember=id;else selectedCandidate=id;rebuildWidgets();
            },supplier->supplier.get()){
                @Override protected void renderWidget(GuiGraphics g,int mx,int my,float t){
                    UiTheme.PAPER.row(g,getX(),getY(),getWidth(),getHeight(),isHoveredOrFocused(),picked);
                    drawPerson(g,row,getX()+2,getY()+1,getWidth()-4);
                }
            });
            button.setTooltip(Tooltip.create(Component.literal(name).append(" · ").append(tr(row.get("online").getAsBoolean()?"online":"offline"))));
        }
        int p=page(side),max=pages(side);
        if(max>1&&!readOnly){
            btn(Component.literal("‹"),x,y+79,28,"plain",()->load(left?p-1:page("members"),left?page("candidates"):p-1)).active=p>0;
            btn(Component.literal("›"),x+w-28,y+79,28,"plain",()->load(left?p+1:page("members"),left?page("candidates"):p+1)).active=p+1<max;
        }
    }
    private void drawPerson(GuiGraphics g,JsonObject row,int x,int y,int width){
        var uuid=java.util.UUID.fromString(row.get("id").getAsString());
        var info=minecraft.getConnection()==null?null:minecraft.getConnection().getPlayerInfo(uuid);
        var skin=info==null?net.minecraft.client.resources.DefaultPlayerSkin.get(uuid):info.getSkin();
        PlayerFaceRenderer.draw(g,skin.texture(),x,y,14);
        g.drawString(font,font.plainSubstrByWidth(row.get("name").getAsString(),width-18),x+18,y+3,UiTheme.PAPER.ink(),false);
    }
    @Override protected void setInitialFocus(){}
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(mode.equals("list")&&input!=null&&input.isFocused()&&(key==257||key==335)){search();return true;}
        return super.keyPressed(key,scan,mods);
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float t){
        g.fillGradient(0,0,width,height,0x80110c09,0x9f130d09);paper.draw(g);
        int x=paper.left(),r=paper.right(),w=paper.column(),y=paper.top()+4,b=paper.body();
        if(mode.equals("list")){
            g.drawString(font,ledger("members"),x,y,UiTheme.PAPER.ink(),false);
            if(!confirmation.isEmpty()){
                int i=0;for(var row:rows("members")){int yy=b+17+i++*19;
                    if(row.get("id").getAsString().equals(selectedMember))UiTheme.PAPER.row(g,x,yy,w,17,false,true);
                    drawPerson(g,row,x+2,yy+1,w-4);
                }
                var m=selected("members");if(m!=null)g.drawWordWrap(font,self(m)?ledger("confirm_leave",title):ledger("confirm_remove",m.get("name").getAsString()),r,b+22,w,UiTheme.PAPER.ink());
                g.drawString(font,tr(confirmation),r,y,UiTheme.PAPER.ink(),false);
            }else g.drawString(font,ledger("candidates"),r,y,UiTheme.PAPER.ink(),false);
        }else {
            g.drawString(font,font.plainSubstrByWidth(title.getString(),w),x,y,UiTheme.PAPER.ink(),false);
            g.drawWordWrap(font,mode.equals("confirm")?tr("consequences",title):tr("invitation",data.get("sender").getAsString(),title),r,b+6,w,UiTheme.PAPER.ink());
        }
    }
    @Override public boolean isPauseScreen(){return false;}
}
