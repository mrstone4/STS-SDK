package com.example.stssdk.core;

import com.example.stssdk.action.EndTurnAction;
import com.example.stssdk.action.PlayCardByUuidAction;
import com.example.stssdk.action.UsePotionAction;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.megacrit.cardcrawl.cards.AbstractCard;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.events.AbstractEvent;
import com.megacrit.cardcrawl.events.GenericEventDialog;
import com.megacrit.cardcrawl.events.RoomEventDialog;
import com.megacrit.cardcrawl.helpers.Hitbox;
import com.megacrit.cardcrawl.helpers.ModHelper;
import com.megacrit.cardcrawl.helpers.SeedHelper;
import com.megacrit.cardcrawl.map.MapEdge;
import com.megacrit.cardcrawl.map.MapRoomNode;
import com.megacrit.cardcrawl.random.Random;
import com.megacrit.cardcrawl.relics.AbstractRelic;
import com.megacrit.cardcrawl.rewards.RewardItem;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.rooms.CampfireUI;
import com.megacrit.cardcrawl.rooms.MonsterRoomBoss;
import com.megacrit.cardcrawl.rooms.RestRoom;
import com.megacrit.cardcrawl.rooms.ShopRoom;
import com.megacrit.cardcrawl.rooms.TreasureRoom;
import com.megacrit.cardcrawl.rooms.TreasureRoomBoss;
import com.megacrit.cardcrawl.screens.CardRewardScreen;
import com.megacrit.cardcrawl.screens.select.GridCardSelectScreen;
import com.megacrit.cardcrawl.screens.select.HandCardSelectScreen;
import com.megacrit.cardcrawl.shop.ShopScreen;
import com.megacrit.cardcrawl.shop.StorePotion;
import com.megacrit.cardcrawl.shop.StoreRelic;
import com.megacrit.cardcrawl.ui.buttons.LargeDialogOptionButton;
import com.megacrit.cardcrawl.ui.buttons.ProceedButton;
import com.megacrit.cardcrawl.ui.buttons.SingingBowlButton;
import com.megacrit.cardcrawl.ui.buttons.SkipCardButton;
import com.megacrit.cardcrawl.ui.campfire.AbstractCampfireOption;
import com.megacrit.cardcrawl.vfx.cardManip.ExhaustCardEffect;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 游戏核心桥接器（所有方法均设计为在游戏主线程中同步执行）。
 * 覆盖完整 S2R 动作闭环：战斗出牌/药水/结束回合、手牌与网格选牌弹窗、战后奖励、选卡、
 * Boss遗物、大地图选路、事件、篝火、商店、宝箱、以及自动开局/返回主菜单。
 */
public class Bridge {
    private static final Logger logger = LogManager.getLogger(Bridge.class);

    public JsonObject getGameState() {
        return StateReader.buildFullState();
    }

    public JsonArray getPlayerRelics() {
        AbstractPlayer p = AbstractDungeon.player;
        return p != null ? Serializer.relicsToJson(p.relics) : new JsonArray();
    }

    public JsonArray getPlayerPotions() {
        AbstractPlayer p = AbstractDungeon.player;
        return p != null ? Serializer.potionsToJson(p.potions) : new JsonArray();
    }

    public JsonArray getMonstersInfo() {
        if (AbstractDungeon.getCurrRoom() == null) {
            return new JsonArray();
        }
        return Serializer.monstersToJson(AbstractDungeon.getCurrRoom().monsters);
    }

    // ===================== 战斗核心动作 =====================

    public JsonObject playCard(Integer cardIndex, String uuid, Integer targetIndex, String targetId) {
        if (!"COMBAT".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen COMBAT, got " + StateReader.getScreenType());
        }
        if (!StateReader.isReadyForCommand()) {
            return fail("NOT_READY", "Game is busy animating or executing actions");
        }
        PlayCardByUuidAction action = new PlayCardByUuidAction(cardIndex, uuid, targetIndex, targetId);
        PlayCardByUuidAction.ActionResult res = action.executeNow();
        if (!res.success) {
            return fail(res.errorCode, res.message);
        }
        return ok(res.message);
    }

    public JsonObject usePotion(String potionId, Integer slotIndex, Integer targetIndex, String targetId, boolean discardOnly) {
        if (!StateReader.isInGame()) {
            return fail("NOT_IN_GAME", "Not currently in a run");
        }
        UsePotionAction action = new UsePotionAction(potionId, slotIndex, targetIndex, targetId, discardOnly);
        UsePotionAction.ActionResult res = action.executeNow();
        if (!res.success) {
            return fail(res.errorCode, res.message);
        }
        return ok(res.message);
    }

    public JsonObject endTurn() {
        if (!"COMBAT".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen COMBAT, got " + StateReader.getScreenType());
        }
        if (!StateReader.isReadyForCommand()) {
            return fail("NOT_READY", "Game is busy animating or executing actions");
        }
        if (!EndTurnAction.triggerNativeEndTurn()) {
            return fail("CANNOT_END_TURN", "End turn button is not enabled");
        }
        return ok("Turn ended");
    }

    // ===================== 战斗内选牌弹窗 =====================

    /**
     * 处理 HandCardSelectScreen（弃牌/消耗/武装升级/变化等手牌选择弹窗）。
     */
    public JsonObject chooseHandCards(List<Integer> indices) {
        if (!"HAND_SELECT".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen HAND_SELECT, got " + StateReader.getScreenType());
        }
        HandCardSelectScreen hs = AbstractDungeon.handCardSelectScreen;
        AbstractPlayer p = AbstractDungeon.player;
        boolean anyNumber = ReflectionUtil.getField(hs, HandCardSelectScreen.class, "anyNumber", Boolean.FALSE);
        boolean forTransform = ReflectionUtil.getField(hs, HandCardSelectScreen.class, "forTransform", Boolean.FALSE);

        // 先把已选中的牌退回手牌，确保幂等
        if (!hs.selectedCards.isEmpty()) {
            for (AbstractCard c : new ArrayList<>(hs.selectedCards.group)) {
                p.hand.addToTop(c);
                hs.selectedCards.group.remove(c);
            }
        }

        int count = indices != null ? indices.size() : 0;
        if (count == 0 && !hs.canPickZero && !anyNumber && !hs.upTo) {
            return fail("INVALID_SELECTION_COUNT", "Must select " + hs.numCardsToSelect + " cards");
        }
        if (!anyNumber && !hs.upTo && count != hs.numCardsToSelect) {
            return fail("INVALID_SELECTION_COUNT", "Expected " + hs.numCardsToSelect + " cards, got " + count);
        }
        if ((hs.upTo || anyNumber) && count > hs.numCardsToSelect && hs.numCardsToSelect > 0 && !anyNumber) {
            return fail("TOO_MANY_CARDS", "Can select at most " + hs.numCardsToSelect + " cards, got " + count);
        }

        List<AbstractCard> chosen = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        if (indices != null) {
            for (Integer idx : indices) {
                if (idx == null || idx < 0 || idx >= p.hand.group.size()) {
                    return fail("INVALID_CARD_INDEX", "Hand card index out of range: " + idx);
                }
                if (!seen.add(idx)) {
                    return fail("DUPLICATE_INDEX", "Duplicate hand card index: " + idx);
                }
                chosen.add(p.hand.group.get(idx));
            }
        }

        for (AbstractCard c : chosen) {
            p.hand.removeCard(c);
            hs.selectedCards.addToTop(c);
        }
        hs.numSelected = hs.selectedCards.size();
        p.hand.refreshHandLayout();

        // 直接确认关闭界面（同时兼容 forTransform 逻辑）
        AbstractDungeon.closeCurrentScreen();
        if (forTransform && hs.selectedCards.size() == 1) {
            if (AbstractDungeon.getCurrRoom().phase == AbstractRoom.RoomPhase.COMBAT) {
                AbstractDungeon.srcTransformCard(hs.selectedCards.getBottomCard());
            } else {
                AbstractDungeon.transformCard(hs.selectedCards.getBottomCard());
            }
            hs.selectedCards.group.clear();
        }
        return ok("Selected " + chosen.size() + " hand card(s)");
    }

    /**
     * 处理 GridCardSelectScreen（全息影像、头槌、预见、篝火升级、商店删牌、事件变化等）。
     */
    public JsonObject chooseGridCards(List<Integer> indices) {
        if (!"GRID".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen GRID, got " + StateReader.getScreenType());
        }
        GridCardSelectScreen gs = AbstractDungeon.gridSelectScreen;
        if (gs.isJustForConfirming) {
            gs.confirmButton.hb.clicked = true;
            return ok("Confirmed grid preview");
        }
        if (gs.confirmScreenUp) {
            gs.confirmButton.hb.clicked = true;
            return ok("Confirmed grid selection");
        }
        if (gs.targetGroup == null) {
            return fail("EMPTY_TARGET_GROUP", "Grid select screen has no targetGroup");
        }

        int numCards = ReflectionUtil.getField(gs, GridCardSelectScreen.class, "numCards", 1);
        int count = indices != null ? indices.size() : 0;
        if (!gs.anyNumber && !gs.forClarity && count != numCards) {
            return fail("INVALID_SELECTION_COUNT", "Expected " + numCards + " card(s), got " + count);
        }

        List<AbstractCard> chosen = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        if (indices != null) {
            for (Integer idx : indices) {
                if (idx == null || idx < 0 || idx >= gs.targetGroup.group.size()) {
                    return fail("INVALID_CARD_INDEX", "Grid card index out of range: " + idx);
                }
                if (!seen.add(idx)) {
                    return fail("DUPLICATE_INDEX", "Duplicate grid card index: " + idx);
                }
                chosen.add(gs.targetGroup.group.get(idx));
            }
        }

        gs.selectedCards.clear();
        for (AbstractCard c : chosen) {
            c.stopGlowing();
            gs.selectedCards.add(c);
        }
        AbstractDungeon.closeCurrentScreen();
        if (AbstractDungeon.screen != AbstractDungeon.CurrentScreen.SHOP) {
            AbstractDungeon.overlayMenu.cancelButton.hide();
        }
        return ok("Selected " + chosen.size() + " grid card(s)");
    }

    // ===================== 战后奖励与选卡 =====================

    public JsonObject claimReward(int index) {
        if (!"COMBAT_REWARD".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen COMBAT_REWARD, got " + StateReader.getScreenType());
        }
        List<RewardItem> rewards = AbstractDungeon.combatRewardScreen.rewards;
        if (index < 0 || index >= rewards.size()) {
            return fail("INVALID_REWARD_INDEX", "Reward index out of range: " + index);
        }
        RewardItem item = rewards.get(index);
        item.isDone = true;
        return ok("Claimed reward at index " + index + " (" + item.type + ")");
    }

    public JsonObject chooseCardReward(int index) {
        if (!"CARD_REWARD".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen CARD_REWARD, got " + StateReader.getScreenType());
        }
        CardRewardScreen crs = AbstractDungeon.cardRewardScreen;
        if (crs.rewardGroup == null || index < 0 || index >= crs.rewardGroup.size()) {
            return fail("INVALID_CARD_INDEX", "Card reward index out of range: " + index);
        }
        AbstractCard picked = crs.rewardGroup.get(index);
        boolean codex = ReflectionUtil.getField(crs, CardRewardScreen.class, "codex", Boolean.FALSE);
        boolean discovery = ReflectionUtil.getField(crs, CardRewardScreen.class, "discovery", Boolean.FALSE);
        boolean chooseOne = ReflectionUtil.getField(crs, CardRewardScreen.class, "chooseOne", Boolean.FALSE);
        boolean draft = ReflectionUtil.getField(crs, CardRewardScreen.class, "draft", Boolean.FALSE);

        SkipCardButton skipBtn = ReflectionUtil.getField(crs, CardRewardScreen.class, "skipButton", null);
        SingingBowlButton bowlBtn = ReflectionUtil.getField(crs, CardRewardScreen.class, "bowlButton", null);
        if (skipBtn != null) {
            skipBtn.hide();
        }
        if (bowlBtn != null) {
            bowlBtn.hide();
        }

        try {
            if (codex) {
                crs.codexCard = picked;
            } else if (discovery) {
                crs.discoveryCard = picked;
            } else if (chooseOne) {
                picked.onChoseThisOption();
                AbstractDungeon.effectList.add(new ExhaustCardEffect(picked));
            } else {
                ReflectionUtil.invokeMethod(crs, CardRewardScreen.class, "acquireCard",
                        new Class<?>[]{AbstractCard.class}, picked);
            }
            ReflectionUtil.invokeMethod(crs, CardRewardScreen.class, "takeReward", new Class<?>[]{});
            if (!draft) {
                AbstractDungeon.closeCurrentScreen();
            } else {
                crs.draftOpen();
            }
        } catch (Exception e) {
            logger.error("[STSSDK] Error choosing card reward", e);
            return fail("CARD_REWARD_ERROR", e.getMessage());
        }
        return ok("Picked card reward: " + picked.cardID);
    }

    public JsonObject skipCardReward(boolean useSingingBowl) {
        if (!"CARD_REWARD".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen CARD_REWARD, got " + StateReader.getScreenType());
        }
        CardRewardScreen crs = AbstractDungeon.cardRewardScreen;
        if (useSingingBowl) {
            SingingBowlButton bowlBtn = ReflectionUtil.getField(crs, CardRewardScreen.class, "bowlButton", null);
            if (bowlBtn == null || bowlBtn.isHidden()) {
                return fail("BOWL_NOT_AVAILABLE", "Singing Bowl is not available");
            }
            bowlBtn.onClick();
            AbstractDungeon.closeCurrentScreen();
            return ok("Used Singing Bowl (+2 Max HP)");
        }
        SkipCardButton skipBtn = ReflectionUtil.getField(crs, CardRewardScreen.class, "skipButton", null);
        boolean skipHidden = skipBtn == null || ReflectionUtil.getField(skipBtn, SkipCardButton.class, "isHidden", Boolean.TRUE);
        if (skipHidden) {
            return fail("SKIP_NOT_AVAILABLE", "Skip button is not available on this card reward");
        }
        skipBtn.hb.clicked = true;
        return ok("Skipped card reward");
    }

    public JsonObject chooseBossRelic(int index) {
        if (!"BOSS_REWARD".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen BOSS_REWARD, got " + StateReader.getScreenType());
        }
        List<AbstractRelic> relics = AbstractDungeon.bossRelicScreen.relics;
        if (index < 0 || index >= relics.size()) {
            return fail("INVALID_RELIC_INDEX", "Boss relic index out of range: " + index);
        }
        AbstractRelic picked = relics.get(index);
        picked.bossObtainLogic();
        return ok("Picked boss relic: " + picked.relicId);
    }

    public JsonObject skipBossRelic() {
        if (!"BOSS_REWARD".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen BOSS_REWARD, got " + StateReader.getScreenType());
        }
        if (AbstractDungeon.getCurrRoom() instanceof TreasureRoomBoss) {
            ((TreasureRoomBoss) AbstractDungeon.getCurrRoom()).chest.close();
        }
        AbstractDungeon.closeCurrentScreen();
        return ok("Skipped boss relic");
    }

    // ===================== 地图 / 事件 / 篝火 / 商店 / 宝箱 =====================

    public JsonObject chooseMapNode(Integer index, Integer x, Integer y, boolean boss) {
        if (!"MAP".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen MAP, got " + StateReader.getScreenType());
        }
        if (boss) {
            if (!Serializer.isBossNodeAvailable()) {
                return fail("BOSS_NOT_AVAILABLE", "Boss node is not currently reachable");
            }
            MapRoomNode curr = AbstractDungeon.getCurrMapNode();
            if (curr != null) {
                curr.taken = true;
                for (MapEdge e : curr.getEdges()) {
                    if (e != null) {
                        e.markAsTaken();
                    }
                }
            }
            CardCrawlGame.music.fadeOutTempBGM();
            MapRoomNode bossNode = new MapRoomNode(-1, 15);
            bossNode.room = new MonsterRoomBoss();
            AbstractDungeon.nextRoom = bossNode;
            if (AbstractDungeon.pathY.size() > 1) {
                AbstractDungeon.pathX.add(AbstractDungeon.pathX.get(AbstractDungeon.pathX.size() - 1));
                AbstractDungeon.pathY.add(AbstractDungeon.pathY.get(AbstractDungeon.pathY.size() - 1) + 1);
            } else {
                AbstractDungeon.pathX.add(1);
                AbstractDungeon.pathY.add(15);
            }
            AbstractDungeon.nextRoomTransitionStart();
            return ok("Entered Boss room");
        }

        List<MapRoomNode> reachable = Serializer.getReachableNextNodes();
        MapRoomNode targetNode = null;
        if (index != null) {
            if (index < 0 || index >= reachable.size()) {
                return fail("INVALID_NODE_INDEX", "Next map node index out of range: " + index + " (reachable: " + reachable.size() + ")");
            }
            targetNode = reachable.get(index);
        } else if (x != null && y != null) {
            for (MapRoomNode n : reachable) {
                if (n.x == x && n.y == y) {
                    targetNode = n;
                    break;
                }
            }
            if (targetNode == null) {
                return fail("NODE_NOT_REACHABLE", "Map node (" + x + "," + y + ") is not reachable");
            }
        } else {
            return fail("MISSING_NODE_SELECTOR", "Provide index, (x, y), or boss=true");
        }

        MapRoomNode curr = AbstractDungeon.currMapNode;
        if (curr != null && curr.y >= 0 && AbstractDungeon.firstRoomChosen) {
            boolean connected = curr.isConnectedTo(targetNode);
            if (!connected && AbstractDungeon.player.hasRelic("WingedGreaves")
                    && AbstractDungeon.player.getRelic("WingedGreaves").counter > 0) {
                AbstractDungeon.player.getRelic("WingedGreaves").counter--;
                AbstractDungeon.player.getRelic("WingedGreaves").flash();
            }
            curr.taken = true;
            for (MapEdge e : curr.getEdges()) {
                if (e != null && e.dstX == targetNode.x && e.dstY == targetNode.y) {
                    e.markAsTaken();
                }
            }
        } else {
            AbstractDungeon.firstRoomChosen = true;
        }

        AbstractDungeon.nextRoom = targetNode;
        AbstractDungeon.pathX.add(targetNode.x);
        AbstractDungeon.pathY.add(targetNode.y);
        CardCrawlGame.metricData.path_taken.add(targetNode.getRoom().getMapSymbol());
        AbstractDungeon.nextRoomTransitionStart();
        return ok("Moving to map node (" + targetNode.x + "," + targetNode.y + ") [" + targetNode.getRoomSymbol(true) + "]");
    }

    public JsonObject chooseEvent(int index) {
        if (!"EVENT".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen EVENT, got " + StateReader.getScreenType());
        }
        AbstractEvent event = AbstractDungeon.getCurrRoom().event;
        if (event == null) {
            return fail("NO_EVENT", "Current room has no active event");
        }
        boolean genericShow = ReflectionUtil.getField(null, GenericEventDialog.class, "show", Boolean.FALSE);
        List<LargeDialogOptionButton> options = genericShow && event.imageEventText != null && !event.imageEventText.optionList.isEmpty()
                ? event.imageEventText.optionList
                : RoomEventDialog.optionList;

        if (index < 0 || index >= options.size()) {
            return fail("INVALID_EVENT_OPTION", "Event option index out of range: " + index);
        }
        LargeDialogOptionButton btn = options.get(index);
        if (btn.isDisabled) {
            return fail("OPTION_DISABLED", "Event option " + index + " is disabled");
        }
        btn.pressed = true;
        return ok("Selected event option " + index);
    }

    @SuppressWarnings("unchecked")
    public JsonObject chooseCampfire(int index) {
        if (!"REST".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen REST, got " + StateReader.getScreenType());
        }
        RestRoom restRoom = (RestRoom) AbstractDungeon.getCurrRoom();
        CampfireUI ui = restRoom.campfireUI;
        if (ui == null || ui.somethingSelected) {
            return fail("CAMPFIRE_ALREADY_USED", "Campfire option has already been selected");
        }
        ArrayList<AbstractCampfireOption> buttons = ReflectionUtil.getField(ui, CampfireUI.class, "buttons", new ArrayList<>());
        if (index < 0 || index >= buttons.size()) {
            return fail("INVALID_CAMPFIRE_OPTION", "Campfire option index out of range: " + index);
        }
        AbstractCampfireOption opt = buttons.get(index);
        if (!opt.usable) {
            return fail("OPTION_NOT_USABLE", "Campfire option " + opt.getClass().getSimpleName() + " is not usable");
        }
        opt.useOption();
        ui.somethingSelected = true;
        return ok("Used campfire option: " + opt.getClass().getSimpleName());
    }

    public JsonObject openShop() {
        if (!"SHOP_ROOM".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen SHOP_ROOM, got " + StateReader.getScreenType());
        }
        AbstractDungeon.shopScreen.open();
        return ok("Opened shop screen");
    }

    @SuppressWarnings("unchecked")
    public JsonObject shopBuy(String category, int index) {
        if (!"SHOP".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen SHOP, got " + StateReader.getScreenType());
        }
        ShopScreen shop = AbstractDungeon.shopScreen;
        AbstractPlayer p = AbstractDungeon.player;
        String cat = category != null ? category.toLowerCase() : "";
        try {
            switch (cat) {
                case "colored_card":
                case "card": {
                    if (index < 0 || index >= shop.coloredCards.size()) {
                        return fail("INVALID_INDEX", "Colored card index out of range: " + index);
                    }
                    AbstractCard card = shop.coloredCards.get(index);
                    if (p.gold < card.price) {
                        return fail("NOT_ENOUGH_GOLD", "Need " + card.price + " gold, have " + p.gold);
                    }
                    ReflectionUtil.invokeMethod(shop, ShopScreen.class, "purchaseCard",
                            new Class<?>[]{AbstractCard.class}, card);
                    return ok("Purchased card: " + card.cardID);
                }
                case "colorless_card": {
                    if (index < 0 || index >= shop.colorlessCards.size()) {
                        return fail("INVALID_INDEX", "Colorless card index out of range: " + index);
                    }
                    AbstractCard card = shop.colorlessCards.get(index);
                    if (p.gold < card.price) {
                        return fail("NOT_ENOUGH_GOLD", "Need " + card.price + " gold, have " + p.gold);
                    }
                    ReflectionUtil.invokeMethod(shop, ShopScreen.class, "purchaseCard",
                            new Class<?>[]{AbstractCard.class}, card);
                    return ok("Purchased colorless card: " + card.cardID);
                }
                case "relic": {
                    ArrayList<StoreRelic> relics = ReflectionUtil.getField(shop, ShopScreen.class, "relics", new ArrayList<>());
                    if (index < 0 || index >= relics.size()) {
                        return fail("INVALID_INDEX", "Store relic index out of range: " + index);
                    }
                    StoreRelic sr = relics.get(index);
                    if (sr.isPurchased) {
                        return fail("ALREADY_PURCHASED", "Relic already purchased");
                    }
                    if (p.gold < sr.price) {
                        return fail("NOT_ENOUGH_GOLD", "Need " + sr.price + " gold, have " + p.gold);
                    }
                    sr.purchaseRelic();
                    return ok("Purchased relic: " + (sr.relic != null ? sr.relic.relicId : index));
                }
                case "potion": {
                    ArrayList<StorePotion> potions = ReflectionUtil.getField(shop, ShopScreen.class, "potions", new ArrayList<>());
                    if (index < 0 || index >= potions.size()) {
                        return fail("INVALID_INDEX", "Store potion index out of range: " + index);
                    }
                    StorePotion sp = potions.get(index);
                    if (sp.isPurchased) {
                        return fail("ALREADY_PURCHASED", "Potion already purchased");
                    }
                    if (p.gold < sp.price) {
                        return fail("NOT_ENOUGH_GOLD", "Need " + sp.price + " gold, have " + p.gold);
                    }
                    sp.purchasePotion();
                    return ok("Purchased potion: " + (sp.potion != null ? sp.potion.ID : index));
                }
                default:
                    return fail("INVALID_CATEGORY", "Unknown shop category: " + category + " (use colored_card/colorless_card/relic/potion)");
            }
        } catch (Exception e) {
            logger.error("[STSSDK] Shop purchase error", e);
            return fail("SHOP_ERROR", e.getMessage());
        }
    }

    public JsonObject shopPurge() {
        if (!"SHOP".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen SHOP, got " + StateReader.getScreenType());
        }
        ShopScreen shop = AbstractDungeon.shopScreen;
        if (!shop.purgeAvailable) {
            return fail("PURGE_UNAVAILABLE", "Card removal service is not available");
        }
        if (AbstractDungeon.player.gold < ShopScreen.actualPurgeCost) {
            return fail("NOT_ENOUGH_GOLD", "Need " + ShopScreen.actualPurgeCost + " gold for purge");
        }
        try {
            ReflectionUtil.invokeMethod(shop, ShopScreen.class, "purchasePurge", new Class<?>[]{});
            return ok("Opened card purge grid screen");
        } catch (Exception e) {
            logger.error("[STSSDK] Shop purge error", e);
            return fail("PURGE_ERROR", e.getMessage());
        }
    }

    public JsonObject openChest() {
        if (!"TREASURE".equals(StateReader.getScreenType())) {
            return fail("WRONG_SCREEN", "Expected screen TREASURE, got " + StateReader.getScreenType());
        }
        AbstractRoom room = AbstractDungeon.getCurrRoom();
        if (room instanceof TreasureRoom) {
            TreasureRoom tr = (TreasureRoom) room;
            if (tr.chest == null || tr.chest.isOpen) {
                return fail("CHEST_ALREADY_OPEN", "Chest is already open");
            }
            tr.chest.isOpen = true;
            tr.chest.open(false);
            return ok("Opened treasure chest");
        } else if (room instanceof TreasureRoomBoss) {
            TreasureRoomBoss trb = (TreasureRoomBoss) room;
            if (trb.chest == null || trb.chest.isOpen) {
                return fail("CHEST_ALREADY_OPEN", "Boss chest is already open");
            }
            trb.chest.isOpen = true;
            trb.chest.open(true);
            return ok("Opened boss chest");
        }
        return fail("NO_CHEST", "No chest in current room");
    }

    public JsonObject proceed() {
        if (!StateReader.isProceedVisible()) {
            return fail("PROCEED_NOT_VISIBLE", "Proceed button is currently hidden");
        }
        Hitbox hb = ReflectionUtil.getField(AbstractDungeon.overlayMenu.proceedButton, ProceedButton.class, "hb", null);
        if (hb == null) {
            return fail("PROCEED_ERROR", "Cannot access ProceedButton hitbox");
        }
        hb.clicked = true;
        return ok("Clicked proceed button");
    }

    public JsonObject cancel() {
        if (!StateReader.isCancelVisible()) {
            return fail("CANCEL_NOT_VISIBLE", "Cancel button is currently hidden");
        }
        AbstractDungeon.overlayMenu.cancelButton.hb.clicked = true;
        return ok("Clicked cancel button");
    }

    // ===================== 外层自动化（开新局 / 回主菜单） =====================

    public JsonObject startRun(String characterName, int ascension, String seedStr) {
        if (CardCrawlGame.mode != CardCrawlGame.GameMode.CHAR_SELECT) {
            return fail("NOT_ON_MAIN_MENU", "start_run can only be called from MAIN_MENU (current mode: " + CardCrawlGame.mode + ")");
        }
        AbstractPlayer.PlayerClass playerClass;
        try {
            String normalized = characterName == null ? "IRONCLAD" : characterName.trim().toUpperCase();
            if ("SILENT".equals(normalized)) {
                normalized = "THE_SILENT";
            }
            playerClass = AbstractPlayer.PlayerClass.valueOf(normalized);
        } catch (IllegalArgumentException e) {
            return fail("INVALID_CHARACTER", "Unknown character: " + characterName + " (use IRONCLAD, THE_SILENT, DEFECT, WATCHER)");
        }

        CardCrawlGame.chosenCharacter = playerClass;
        Settings.isDailyRun = false;
        Settings.isEndless = false;
        Settings.isTrial = false;
        ModHelper.setModsFalse();

        if (seedStr != null && !seedStr.trim().isEmpty()) {
            long parsedSeed = SeedHelper.getLong(seedStr.trim().toUpperCase());
            Settings.seed = parsedSeed;
            Settings.seedSet = true;
        } else {
            Random rng = new Random(System.nanoTime());
            Settings.seed = SeedHelper.generateUnoffensiveSeed(rng);
            Settings.seedSet = false;
        }

        int clampedAsc = Math.max(0, Math.min(20, ascension));
        AbstractDungeon.isAscensionMode = clampedAsc > 0;
        AbstractDungeon.ascensionLevel = clampedAsc;
        AbstractDungeon.generateSeeds();

        CardCrawlGame.mainMenuScreen.isFadingOut = true;
        CardCrawlGame.mainMenuScreen.fadeOutMusic();
        logger.info("[STSSDK] Starting run: class={}, ascension={}, seed={}",
                playerClass, clampedAsc, SeedHelper.getString(Settings.seed));
        return ok("Starting run (" + playerClass + ", A" + clampedAsc + ", seed=" + SeedHelper.getString(Settings.seed) + ")");
    }

    public JsonObject returnToMenu() {
        CardCrawlGame.startOver();
        return ok("Returning to main menu");
    }

    // ===================== 统一响应封装 =====================

    private static JsonObject ok(String message) {
        JsonObject res = new JsonObject();
        res.addProperty("ok", true);
        res.addProperty("status", "ok");
        res.addProperty("message", message);
        return res;
    }

    private static JsonObject fail(String errorCode, String errorMessage) {
        JsonObject res = new JsonObject();
        res.addProperty("ok", false);
        res.addProperty("status", "error");
        res.addProperty("error_code", errorCode);
        res.addProperty("error", errorMessage);
        return res;
    }
}
