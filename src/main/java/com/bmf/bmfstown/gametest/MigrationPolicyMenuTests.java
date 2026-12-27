package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.ChroniclePackets;
import com.bmf.bmfstown.network.MigrationPolicyPackets;
import com.bmf.bmfstown.network.MigrationPolicyPackets.Action;
import com.bmf.bmfstown.network.MigrationPolicyPackets.View;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.WandererState;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import static com.bmf.bmfstown.network.MigrationPolicyPackets.*;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigrationPolicyMenuTests {
    private static Action open(Town t){return new Action(OPEN,t.id(),UUID.randomUUID(),NONE,NONE,false,0);}
    private static Action write(View v,boolean on,int n){return new Action(SAVE,v.town(),v.window(),v.token(),v.revision(),on,n);}
    @GameTest(template="smoketests.empty3x3x3")
    public static void policyRequiresFormalMembershipAndFreshView(GameTestHelper h){
        var level=h.getLevel();var data=TownSaveData.get(level);var policy=WandererState.get(level);
        var a=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"policy_alice"));
        var b=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"policy_bob"));
        var pos=h.absolutePos(BlockPos.ZERO);
        var t=new Town(UUID.randomUUID(),"Test A","A",level.dimension().location().toString(),pos,pos);
        var other=new Town(UUID.randomUUID(),"Test B","B",level.dimension().location().toString(),pos.east(),pos.east());
        data.add(t);data.add(other);other.addMember(b.getUUID(),"B");
        try{
            h.assertTrue(ChroniclePackets.canRead(a,t) && reply(a,open(t)).result()==DENIED,
                    "A legacy chronicle reader is not a policy manager");
            t.addMember(a.getUUID(),"A");t.addMember(b.getUUID(),"B");
            var av=reply(a,open(t));var bv=reply(b,open(t));
            h.assertTrue(av.threshold()==30 && av.enabled() && av.population()==0,"View uses default policy and formal population");
            h.assertTrue(reply(b,write(av,false,9)).result()==DENIED,"Another connection cannot use the grant");
            h.assertTrue(reply(a,write(av,false,-1)).result()==INVALID && policy.isEnabled(t.id()),
                    "Negative number cannot partly apply the switch");
            var after=reply(a,write(av,true,100));
            h.assertTrue(after.result()==SAVED && after.threshold()==100,"Valid edit accepted");
            var stale=reply(b,write(bv,false,0));
            h.assertTrue(stale.result()==CHANGED && stale.threshold()==100 && policy.isEnabled(t.id()),
                    "Stale submit returns fresh values without overwriting even the switch");
            h.assertTrue(reply(b,write(stale,false,0)).result()==SAVED && !policy.isEnabled(t.id()) && policy.threshold(t.id())==0,
                    "A deliberate zero threshold is valid");
            h.assertTrue(policy.threshold(other.id())==30 && policy.isEnabled(other.id()),"Independent towns");
            var openedAgain=reply(a,open(t));
            h.assertTrue(reply(a,write(after,true,5)).result()==DENIED,"Opening a new panel invalidates stale grants");
            h.assertTrue(reply(a,write(openedAgain,true,Integer.MAX_VALUE)).result()==SAVED
                    && policy.threshold(t.id())==Integer.MAX_VALUE,"No arbitrary small population limit");
            t.removeMember(b.getUUID());
            var revoked=reply(b,write(stale,false,1));
            h.assertTrue(revoked.result()==DENIED && revoked.name().isEmpty() && revoked.population()==0
                    && policy.threshold(t.id())==Integer.MAX_VALUE,"Revoked tab cannot edit or read settings");
            data.remove(t.id().toString(),null);
            h.assertTrue(reply(a,open(t)).result()==DENIED,"A removed target is not a valid town");
        }finally{data.remove(t.id().toString(),null);data.remove(other.id().toString(),null);}
        h.succeed();
    }
}
