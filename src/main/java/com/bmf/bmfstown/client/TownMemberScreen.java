package com.bmf.bmfstown.client;

import com.bmf.bmfstown.network.TownMemberPackets;
import com.google.gson.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/** Roster UI; all mutations and confirmation tokens belong to the server. */
public final class TownMemberScreen extends Screen implements com.bmf.bmfstown.client.ui.UiNavigation.ExitChain {
    final String town,mode;
    final JsonObject data;
    final Screen back;
    EditBox input;
    private TownMemberScreen(String town,String mode,JsonObject data,Screen back){
        super(Component.literal(data.get("name").getAsString()));this.town=town;this.mode=mode;this.data=data;this.back=back;
    }
    static Component tr(String key,Object...args){return Component.translatable("member.bmfstown."+key,args);}
    public static void open(String town){send(town,"list","0|");}
    static Screen pendingScreen; static String pendingTown;
    static void send(String town,String action,String arg){if(action.equals("list")||action.equals("invite")||action.equals("remove")){pendingScreen=Minecraft.getInstance().screen;pendingTown=town;}PacketDistributor.sendToServer(new TownMemberPackets.Action(town,action,arg));}
    public static void receive(TownMemberPackets.View v){
        var mc=Minecraft.getInstance();var prev=mc.screen;
        if(v.op().equals("list")){if(pendingScreen!=prev||!v.town().equals(pendingTown))return;pendingScreen=null;pendingTown=null;}
        if (v.op().equals("closed")) {
            Screen next = prev;
            while (next instanceof TownMemberScreen roster && roster.town.equals(v.town())) {
                next = roster.back;
            }
            if (next != prev) mc.setScreen(next);
            if (v.town().equals(pendingTown)) {
                pendingScreen = null;
                pendingTown = null;
            }
            return;
        }
        var s=new TownMemberScreen(v.town(),v.op(),JsonParser.parseString(v.json()).getAsJsonObject(),
            prev instanceof TownMemberScreen p&&v.op().equals("list")?p.back:prev);
        if(prev instanceof TownMemberScreen p&&p.mode.equals("list")&&s.mode.equals("list")&&p.input!=null)s.search=p.input.getValue();
        mc.setScreen(s);
    }
    String search="";
    @Override public void exitAll(){
        if(mode.equals("confirm"))send(town,"cancel",data.get("nonce").getAsString());
        pendingScreen=null;pendingTown=null;minecraft.setScreen(null);
    }
    @Override public void onClose(){if(mode.equals("confirm"))send(town,"cancel",data.get("nonce").getAsString());pendingScreen=null;pendingTown=null;minecraft.setScreen(back);}
    int w(){return Math.min(270,width-6);} int h(){return Math.min(188,height-4);}
    int ax(int off){return (width-w())/2+off*w()/270;} int ay(int off){return (height-h())/2+off*h()/188;}
    Button btn(Component text,int x,int y,int w,Runnable r){return addRenderableWidget(Button.builder(text,b->r.run()).bounds(ax(x),ay(y),Math.max(1,w*w()/270),Math.max(11,19*h()/188)).build());}
    @Override protected void init(){
        int x=0,y=0;
        if(mode.equals("list")){
            input=addRenderableWidget(new EditBox(font,ax(x),ay(y+24),172*w()/270,Math.max(12,18*h()/188),tr("search")));input.setMaxLength(80);input.setValue(search);input.setHint(tr("search"));
            btn(tr("search"),x+176,y+24,94,()->send(town,"list","0|"+input.getValue()));
            int row=0;
            for(var e:data.getAsJsonArray("rows")){
                var o=e.getAsJsonObject();String id=o.get("id").getAsString();boolean member=o.get("member").getAsBoolean(),me=minecraft.player!=null&&id.equals(minecraft.player.getUUID().toString());
                Button b=btn(tr(me?"leave":member?"remove":"invite"),x+184,y+48+row*21,86,()->send(town,me?"leave":member?"remove":"invite",id));
                if(me&&data.get("count").getAsInt()==1){b.active=false;b.setTooltip(Tooltip.create(tr("last")));}row++;
            }
            int page=data.get("page").getAsInt(),pages=data.get("pages").getAsInt();
            btn(Component.literal("<"),x,y+138,36,()->send(town,"list",(page-1)+"|"+input.getValue())).active=page>0;
            btn(Component.literal(">"),x+93,y+138,36,()->send(town,"list",(page+1)+"|"+input.getValue())).active=page+1<pages;
            btn(tr("disband"),x+150,y+162,120,()->send(town,"challenge",""));btn(tr("cancel"),x,y+162,90,this::onClose);
        }else if(mode.equals("confirm")){
            input=addRenderableWidget(new EditBox(font,ax(x),ay(y+100),w(),Math.max(12,19*h()/188),tr("type")));input.setMaxLength(Math.max(160,title.getString().length()));input.setHint(tr("type"));
            Button b=btn(tr("disband"),x+140,y+130,130,()->send(town,"confirm",data.get("nonce").getAsString()+"|"+input.getValue()));b.active=false;
            input.setResponder(v->b.active=v.equals(title.getString()));btn(tr("cancel"),x,y+130,130,this::onClose);
        }else if(mode.equals("invited")){
            btn(tr("accept"),x,y+115,130,()->{send(town,"accept",data.get("nonce").getAsString());onClose();});
            btn(tr("reject"),x+140,y+115,130,()->{send(town,"reject",data.get("nonce").getAsString());onClose();});
        }
    }
    @Override public void render(GuiGraphics g,int mx,int my,float t){
        super.render(g,mx,my,t);int x=0,y=0;
        g.drawCenteredString(font,font.plainSubstrByWidth(title.getString(),w()-6),width/2,ay(y+5),0xffffff);
        if(mode.equals("list")){
            int i=0;for(var e:data.getAsJsonArray("rows")){var o=e.getAsJsonObject();int yy=y+53+21*i++;boolean online=o.get("online").getAsBoolean();
                var uuid=java.util.UUID.fromString(o.get("id").getAsString());var p=minecraft.getConnection()==null?null:minecraft.getConnection().getPlayerInfo(uuid);
                var skin=p==null?net.minecraft.client.resources.DefaultPlayerSkin.get(uuid):p.getSkin();
                net.minecraft.client.gui.components.PlayerFaceRenderer.draw(g,skin.texture(),ax(x),ay(yy)-2,Math.min(14,18*h()/188));
                g.drawString(font,font.plainSubstrByWidth(o.get("name").getAsString(),108*w()/270),ax(x+18),ay(yy),0xffffff);g.drawString(font,tr(online?"online":"offline"),ax(x+129),ay(yy),online?0x99ff99:0xbbbbbb);
            }g.drawCenteredString(font,(data.get("page").getAsInt()+1)+"/"+data.get("pages").getAsInt(),ax(x+64),ay(y+144),0xffffff);
        }else g.drawWordWrap(font,mode.equals("confirm")?tr("consequences",title):tr("invitation",data.get("sender").getAsString(),title),ax(x),ay(y+37),w(),0xffffff);
    }
    @Override public boolean isPauseScreen(){return false;}
}
