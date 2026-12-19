package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.KnowledgeState;
import com.bmf.bmfstown.entity.domain.ResidentSnapshot;
import com.bmf.bmfstown.entity.domain.TraitState;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.unlock.UnlockState;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 服务端可靠的指南发现来源。客户端只发"我查看了哪个镇民/打开了指南"，
 * 具体可发现内容全部在这里从权威数据核对：
 * <ul>
 *   <li>镇民实体：当前职业、唯一特性/模仿、已学/已装备知识书；</li>
 *   <li>玩家本人：随身物品（成书、mod 配方产物）与已解锁配方书；</li>
 *   <li>城镇：本人是镇长或明确成员时，该镇已解锁的炼金秘传。</li>
 * </ul>
 * 不做全表定时扫描，也不读取其他玩家或全服的发现进度。
 */
public final class GuideDiscovery {

    private GuideDiscovery() {}

    /** 镇民面板打开或同步快照变化时，由服务端从真实实体计算应发现条目。 */
    public static Set<String> fromResident(Resident resident) {
        Set<String> ids = new LinkedHashSet<>();
        if (resident == null) return ids;

        ResidentSnapshot snap = resident.getArchive();
        if (snap != null) {
            if (snap.axes() != null) ids.add("axes");
            if (snap.hasPreferenceViews()) ids.add("preferences");
            if (!snap.skills().isEmpty()) ids.add("professions");
            if (!snap.perks(snap.profession()).isEmpty()) ids.add("perks");
            if (snap.totalBooksRead() > 0) ids.add("books");
        }

        ProfessionType profession = resident.getIdentity() == null ? null : resident.getIdentity().profession();
        if (profession != null && profession.isReal()) {
            ids.add("professions");
            String entry = GuideCollection.professionEntryId(profession);
            if (entry != null) ids.add(entry);
            String guide = GuideCollection.professionGuideEntry(profession);
            if (guide != null) ids.add(guide);
        }

        TraitState traits = resident.getTraitState();
        if (traits != null) {
            if (traits.trait() != null) {
                ids.add("traits");
                addTrait(ids, traits.trait());
            }
            if (traits.isMimicking()) {
                // 伪装期间特性栏显示被模仿者的特性并标注 GATTACA；两项都如实记入。
                ids.add("traits");
                addTrait(ids, TraitType.GATTACA);
                addTrait(ids, TraitType.byId(traits.mimicTraitId()));
            }
        }

        KnowledgeState knowledge = resident.getKnowledge();
        if (knowledge != null) {
            Set<String> learned = knowledge.learnedBooks();
            String equipped = knowledge.equippedBookId();
            if (!learned.isEmpty() || (equipped != null && !equipped.isEmpty())) {
                ids.add("knowledge");
                for (String raw : learned) addBookDiscoveries(ids, raw);
                addBookDiscoveries(ids, equipped);
            }
        }

        if (resident.getStatus() != null && !resident.getStatus().thoughts().isEmpty()) {
            ids.add("thoughts");
        }
        if (resident.getMemoryState() != null && !resident.getMemoryState().experiences().isEmpty()) {
            ids.add("memory");
        }
        return ids;
    }

    private static void addTrait(Set<String> ids, TraitType trait) {
        if (trait == null || trait.isRetiredPrimary()) return;
        String entry = GuideCollection.traitEntryId(trait);
        if (entry != null && GuideCollection.entry(entry) != null) ids.add(entry);
    }

    private static void addBookDiscoveries(Set<String> ids, String raw) {
        if (raw == null || raw.isEmpty()) return;
        var book = SpecialBookRegistry.byId(raw);
        if (book != null) addDraftDiscoveries(ids, book.draft());
    }

    private static void addDraftDiscoveries(Set<String> ids, BookDraft draft) {
        if (draft instanceof BookDraft.Perk perk) {
            String entry = GuideCollection.bookEntryId(perk.perkId());
            if (entry != null && GuideCollection.entry(entry) != null) ids.add(entry);
        } else if (draft instanceof BookDraft.Unlock unlock) {
            String entry = GuideCollection.alchemyRecipeEntryId(unlock.unlockId());
            if (entry != null && GuideCollection.entry(entry) != null) ids.add(entry);
        }
    }

    /** 玩家本人实际接触的物品与已知配方书；不扫描城镇，供捡物/容器/合成等常规刷新使用。 */
    public static Set<String> fromPlayer(ServerPlayer player) {
        Set<String> ids = new LinkedHashSet<>();
        if (player == null || player.getInventory() == null) return ids;

        if (player.containerMenu != null) inspectStack(ids, player.containerMenu.getCarried());
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            inspectStack(ids, player.getInventory().getItem(i));
        }
        inspectStack(ids, player.getOffhandItem());

        for (String path : GuideCollection.modRecipePaths()) {
            ResourceLocation recipe = ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, path);
            if (player.getRecipeBook().contains(recipe)) {
                addRecipe(ids, path);
            }
        }
        return ids;
    }

    /** 单独核对实际接触的物品栈（如合成/烧炼事件结果），不要求它已进入背包。 */
    public static Set<String> fromStack(ItemStack stack) {
        Set<String> ids = new LinkedHashSet<>();
        inspectStack(ids, stack);
        return ids;
    }

    /** 仅本人为镇长或明确成员的城镇已解锁的炼金秘传；只在登录或打开手册请求时检查。 */
    public static Set<String> fromTownUnlocks(ServerPlayer player) {
        Set<String> ids = new LinkedHashSet<>();
        if (player == null) return ids;
        ServerLevel level = player.serverLevel();
        UnlockState unlocks = UnlockState.get(level);
        UUID playerId = player.getUUID();
        for (Town town : TownSaveData.get(level).allTowns()) {
            if (!town.members().containsKey(playerId)) continue;
            for (String unlocked : unlocks.allIds(town.id())) {
                String entry = GuideCollection.alchemyRecipeEntryId(unlocked);
                if (entry != null && GuideCollection.entry(entry) != null) ids.add(entry);
            }
        }
        return ids;
    }

    /** 登录与打开手册时合并核对本人接触和所属城镇秘传。 */
    public static Set<String> fromPlayerWithTown(ServerPlayer player) {
        Set<String> ids = new LinkedHashSet<>(fromPlayer(player));
        ids.addAll(fromTownUnlocks(player));
        return ids;
    }

    private static void inspectStack(Set<String> ids, ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;
        if (stack.is(ModItems.FINISHED_BOOK.get())) {
            BookContent content = stack.get(ModDataComponents.BOOK_CONTENT.get());
            if (content != null && content.isFinished()) {
                addDraftDiscoveries(ids, content.draft());
            }
        }
        Item item = stack.getItem();
        if (item == ModItems.TOWN_HANDBOOK.get()) {
            addRecipe(ids, "town_handbook");
        } else if (item == ModItems.TOWN_WAND.get()) {
            addRecipe(ids, "town_wand");
        } else if (item == ModItems.BOOKKEEPING_DESK.get()) {
            addRecipe(ids, "bookkeeping_desk");
        } else if (item == ModItems.BULLETIN_BOARD.get()) {
            addRecipe(ids, "bulletin_board");
        } else if (item == ModItems.TACK_RACK.get()) {
            addRecipe(ids, "tack_rack");
        } else if (item == ModItems.WALL_CALENDAR.get()) {
            addRecipe(ids, "wall_calendar");
        } else if (item == ModItems.TAVERN_MENU_BOARD.get()) {
            addRecipe(ids, "tavern_menu_board");
            addRecipe(ids, "tavern_menu_board_from_tavern_menu_book");
        } else if (item == ModItems.TAVERN_MENU_BOOK.get()) {
            addRecipe(ids, "tavern_menu_book_from_tavern_menu_board");
        } else if (item == ModItems.MATERIAL_SAND.get()) {
            addRecipe(ids, "glass_from_material_sand_smelting");
        }
    }

    private static void addRecipe(Set<String> ids, String path) {
        String entry = GuideCollection.recipeEntryId(path);
        if (entry != null && GuideCollection.entry(entry) != null) ids.add(entry);
    }

    /**
     * 只有能实际打开镇民面板的情形才接受快照观察：近处 8 格，或本镇有权限的成员
     * 通过手册查看本镇镇民。不会因为发送任意实体 ID 就解锁未见的镇民。
     */
    public static boolean canObserveResident(ServerPlayer player, Resident resident) {
        if (player == null || resident == null || player.level() != resident.level()) return false;
        if (!resident.isAlive() || player.isSpectator() || HostileEncounters.managedActor(resident)) {
            return false;
        }
        if (player.isCloseEnough(resident, 8.0D)) return true;
        var identity = resident.getIdentity();
        if (identity == null) return false;
        UUID townId = identity.isForeignVisitor() ? identity.foreignHostTownId() : identity.townId();
        if (townId == null) return false;
        ServerLevel level = player.serverLevel();
        Town town = TownSaveData.get(level).findTown(townId);
        if (town == null || !town.dimension().equals(level.dimension().location().toString())) return false;
        return town.members().containsKey(player.getUUID());
    }

    /** 当前打开的容器菜单必须正是对应镇民的面板，避免只凭实体 ID 远程扫描镇民。 */
    public static boolean canObserveResidentFromMenu(ServerPlayer player, Resident resident) {
        if (player == null || resident == null) return false;
        if (!(player.containerMenu instanceof ResidentMenu menu)) return false;
        if (menu.getResident() != resident) return false;
        return canObserveResident(player, resident);
    }
}
