package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.Town;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TownMemberManagementTests {
    @GameTest(template="smoketests.empty3x3x3")
    public static void sequentialServerActionsCannotRemoveLastMember(GameTestHelper h){
        UUID founder=UUID.randomUUID(), other=UUID.randomUUID();
        Town t=new Town(UUID.randomUUID(),"Town","founder","minecraft:overworld",BlockPos.ZERO,BlockPos.ZERO);
        t.setOwnerId(founder);
        h.assertTrue(t.isMember(other)&&t.members().isEmpty(),"legacy compatibility is not formal membership");
        t.addMember(founder,"Alice");t.addMember(other,"Bob");
        h.assertTrue("Alice".equals(t.removeMemberByName("aLiCe")),"founder may leave");
        h.assertTrue(t.removeMember(other)==null&&t.removeMemberByName("bOb")==null,"second serialized mutation cannot empty town");
        Town reloaded=Town.load(t.save());
        h.assertTrue(reloaded.isMember(other)&&!reloaded.isMember(founder)&&founder.equals(reloaded.ownerId()),"historical founder has no management right after reload");
        h.succeed();
    }
}
