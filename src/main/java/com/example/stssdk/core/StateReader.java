package com.example.stssdk.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.megacrit.cardcrawl.actions.GameActionManager;
import com.megacrit.cardcrawl.cards.AbstractCard;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.events.AbstractEvent;
import com.megacrit.cardcrawl.events.GenericEventDialog;
import com.megacrit.cardcrawl.events.RoomEventDialog;
import com.megacrit.cardcrawl.helpers.SeedHelper;
import com.megacrit.cardcrawl.relics.AbstractRelic;
import com.megacrit.cardcrawl.rewards.RewardItem;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.rooms.CampfireUI;
import com.megacrit.cardcrawl.rooms.EventRoom;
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
import com.megacrit.cardcrawl.ui.panels.EnergyPanel;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * S2R 全局状态观测与就绪状态判定器。
 * 所有方法仅允许在游戏主线程中调用（由 MainThreadDispatcher 保障）。
 */
public final class StateReader {
    private static final AtomicLong STATE_SEQ = new AtomicLong(0);

    private StateReader() {
    }

    public static boolean isInGame() {
        return CardCrawlGame.mode == CardCrawlGame.GameMode.GAMEPLAY
                && AbstractDungeon.player != null
                && AbstractDungeon.getCurrRoom() != null;
    }

    /**
     * 判断当前界面类型（统一的状态机枚举名，供 Python 侧分发观测和动作掩码）。
     */
    public static String getScreenType() {
        if (!isInGame()) {
            return "MAIN_MENU";
        }
        AbstractDungeon.CurrentScreen screen = AbstractDungeon.screen;
        if (screen != null && screen != AbstractDungeon.CurrentScreen.NONE) {
            return screen.name();
        }
        AbstractRoom room = AbstractDungeon.getCurrRoom();
        if (room.phase == AbstractRoom.RoomPhase.COMBAT) {
            return "COMBAT";
        }
        if (room.phase == AbstractRoom.RoomPhase.EVENT || (room instanceof EventRoom && room.event != null)) {
            return "EVENT";
        }
        if (room instanceof RestRoom) {
            return "REST";
        }
        if (room instanceof ShopRoom) {
            return "SHOP_ROOM";
        }
        if (room instanceof TreasureRoom || room instanceof TreasureRoomBoss) {
            return "TREASURE";
        }
        return "NONE";
    }

    /**
     * 精确判定当前是否处于等待玩家输入的安全状态（动画与队列均已结算完毕）。
     */
    public static boolean isReadyForCommand() {
        if (CardCrawlGame.mode == CardCrawlGame.GameMode.CHAR_SELECT) {
            return CardCrawlGame.mainMenuScreen != null
                    && !CardCrawlGame.mainMenuScreen.isFadingOut
                    && !CardCrawlGame.isPopupOpen;
        }
        if (!isInGame()) {
            return false;
        }
        if (AbstractDungeon.isFadingOut || AbstractDungeon.isFadingIn || CardCrawlGame.isPopupOpen) {
            return false;
        }

        AbstractRoom room = AbstractDungeon.getCurrRoom();
        AbstractDungeon.CurrentScreen screen = AbstractDungeon.screen;

        if (screen == AbstractDungeon.CurrentScreen.HAND_SELECT) {
            boolean waitThenClose = ReflectionUtil.getField(
                    AbstractDungeon.handCardSelectScreen,
                    HandCardSelectScreen.class,
                    "waitThenClose",
                    Boolean.FALSE
            );
            return !waitThenClose;
        }
        if (screen == AbstractDungeon.CurrentScreen.GRID
                || screen == AbstractDungeon.CurrentScreen.COMBAT_REWARD
                || screen == AbstractDungeon.CurrentScreen.CARD_REWARD
                || screen == AbstractDungeon.CurrentScreen.BOSS_REWARD
                || screen == AbstractDungeon.CurrentScreen.SHOP
                || screen == AbstractDungeon.CurrentScreen.MAP
                || screen == AbstractDungeon.CurrentScreen.DEATH
                || screen == AbstractDungeon.CurrentScreen.VICTORY) {
            return true;
        }
        if (screen != null && screen != AbstractDungeon.CurrentScreen.NONE) {
            return false;
        }

        // 战斗主界面
        if (room.phase == AbstractRoom.RoomPhase.COMBAT) {
            if (AbstractRoom.waitTimer > 0.0F) {
                return false;
            }
            GameActionManager am = AbstractDungeon.actionManager;
            if (am == null) {
                return false;
            }
            if (!am.actions.isEmpty() || !am.cardQueue.isEmpty() || am.currentAction != null) {
                return false;
            }
            if (am.phase != GameActionManager.Phase.WAITING_ON_USER) {
                return false;
            }
            if (am.turnHasEnded || am.usingCard || AbstractDungeon.player.endTurnQueued) {
                return false;
            }
            if (!AbstractDungeon.player.limbo.isEmpty()) {
                return false;
            }
            if (AbstractDungeon.overlayMenu == null || !AbstractDungeon.overlayMenu.endTurnButton.enabled) {
                return false;
            }
            // 确保所有存活怪物已完成首回合意图初始化（避免返回 DEBUG / -1）
            if (room.monsters != null && room.monsters.monsters != null) {
                for (com.megacrit.cardcrawl.monsters.AbstractMonster m : room.monsters.monsters) {
                    if (m != null && !m.isDeadOrEscaped()
                            && (m.intent == null || m.intent == com.megacrit.cardcrawl.monsters.AbstractMonster.Intent.DEBUG)) {
                        return false;
                    }
                }
            }
            return true;
        }

        // 事件房（包含开局涅奥）
        if (room.phase == AbstractRoom.RoomPhase.EVENT || room.event != null) {
            if (room.event != null && room.event.waitTimer > 0.0F) {
                return false;
            }
            return hasVisibleEventOptions(room.event) || isProceedVisible();
        }

        // 篝火 / 商店房间 / 宝箱房 / 房间已完成
        if (room instanceof RestRoom) {
            RestRoom rr = (RestRoom) room;
            return rr.campfireUI != null && (!rr.campfireUI.somethingSelected || isProceedVisible());
        }
        if (room instanceof ShopRoom || room instanceof TreasureRoom || room instanceof TreasureRoomBoss) {
            return true;
        }
        return room.phase == AbstractRoom.RoomPhase.COMPLETE && isProceedVisible();
    }

    public static boolean isProceedVisible() {
        if (AbstractDungeon.overlayMenu == null || AbstractDungeon.overlayMenu.proceedButton == null) {
            return false;
        }
        boolean isHidden = ReflectionUtil.getField(
                AbstractDungeon.overlayMenu.proceedButton,
                ProceedButton.class,
                "isHidden",
                Boolean.TRUE
        );
        return !isHidden;
    }

    public static boolean isCancelVisible() {
        return AbstractDungeon.overlayMenu != null
                && AbstractDungeon.overlayMenu.cancelButton != null
                && !AbstractDungeon.overlayMenu.cancelButton.isHidden;
    }

    public static boolean hasVisibleEventOptions(AbstractEvent event) {
        if (event == null) {
            return false;
        }
        boolean genericShow = ReflectionUtil.getField(null, GenericEventDialog.class, "show", Boolean.FALSE);
        if (genericShow && event.imageEventText != null && !event.imageEventText.optionList.isEmpty()) {
            return true;
        }
        boolean roomShow = ReflectionUtil.getField(event.roomEventText, RoomEventDialog.class, "show", Boolean.FALSE);
        return roomShow && !RoomEventDialog.optionList.isEmpty();
    }

    /**
     * 导出完整 S2R 状态快照（同时保留旧版字段名以向后兼容）。
     */
    public static JsonObject buildFullState() {
        JsonObject root = new JsonObject();
        long seq = STATE_SEQ.incrementAndGet();
        boolean inGame = isInGame();
        String screenType = getScreenType();
        boolean ready = isReadyForCommand();

        root.addProperty("state_seq", seq);
        root.addProperty("frame", MainThreadDispatcher.getFrameCount());
        root.addProperty("in_game", inGame);
        root.addProperty("ready_for_command", ready);
        root.addProperty("screen_type", screenType);
        root.add("available_commands", buildAvailableCommands(inGame, screenType));

        if (!inGame) {
            JsonObject menu = new JsonObject();
            menu.addProperty("mode", CardCrawlGame.mode != null ? CardCrawlGame.mode.name() : "UNKNOWN");
            menu.addProperty("fast_mode", Settings.FAST_MODE);
            root.add("screen_state", menu);
            return root;
        }

        AbstractPlayer p = AbstractDungeon.player;
        AbstractRoom room = AbstractDungeon.getCurrRoom();
        boolean inCombat = room.phase == AbstractRoom.RoomPhase.COMBAT;

        root.addProperty("room_type", room.getClass().getSimpleName());
        root.addProperty("room_phase", room.phase != null ? room.phase.name() : "UNKNOWN");
        root.addProperty("in_combat", inCombat);
        root.addProperty("act", AbstractDungeon.actNum);
        root.addProperty("floor", AbstractDungeon.floorNum);
        root.addProperty("ascension", AbstractDungeon.ascensionLevel);
        root.addProperty("seed", Settings.seed != null ? SeedHelper.getString(Settings.seed) : "");
        root.addProperty("character", p.chosenClass != null ? p.chosenClass.name() : "UNKNOWN");
        root.addProperty("turn", inCombat ? GameActionManager.turn : 0);
        root.addProperty("proceed_available", isProceedVisible());
        root.addProperty("cancel_available", isCancelVisible());
        root.addProperty("has_ruby_key", Settings.hasRubyKey);
        root.addProperty("has_emerald_key", Settings.hasEmeraldKey);
        root.addProperty("has_sapphire_key", Settings.hasSapphireKey);
        root.addProperty("in_burning_elite", AbstractDungeon.currMapNode != null && AbstractDungeon.currMapNode.hasEmeraldKey);
        root.addProperty("purge_cost", ShopScreen.actualPurgeCost);
        root.addProperty("boss_encounter", AbstractDungeon.bossKey != null ? AbstractDungeon.bossKey : "");

        // 玩家信息（同时在顶层保留旧版 hp/maxHp/energy 字段兼容老调用方）
        int currentEnergy = EnergyPanel.totalCount;
        int maxEnergy = p.energy != null ? p.energy.energyMaster : 0;

        root.addProperty("hp", p.currentHealth);
        root.addProperty("maxHp", p.maxHealth);
        root.addProperty("energy", currentEnergy);
        root.addProperty("block", p.currentBlock);
        root.addProperty("gold", p.gold);

        JsonObject playerObj = new JsonObject();
        playerObj.addProperty("hp", p.currentHealth);
        playerObj.addProperty("max_hp", p.maxHealth);
        playerObj.addProperty("block", p.currentBlock);
        playerObj.addProperty("energy", currentEnergy);
        playerObj.addProperty("max_energy", maxEnergy);
        playerObj.addProperty("gold", p.gold);
        playerObj.addProperty("character", p.chosenClass != null ? p.chosenClass.name() : "UNKNOWN");
        playerObj.addProperty("cards_played_this_turn",
                AbstractDungeon.actionManager != null ? AbstractDungeon.actionManager.cardsPlayedThisTurn.size() : 0);
        playerObj.add("powers", Serializer.powersToJson(p.powers));
        if (p.maxOrbs > 0) {
            playerObj.addProperty("max_orbs", p.maxOrbs);
            playerObj.add("orbs", Serializer.orbsToJson(p.orbs));
        }
        if (p.stance != null) {
            playerObj.addProperty("stance", p.stance.ID);
        }
        root.add("player", playerObj);

        // 遗物与药水
        JsonArray relics = Serializer.relicsToJson(p.relics);
        JsonArray potions = Serializer.potionsToJson(p.potions);
        root.add("relics", relics);
        root.add("potions", potions);
        root.add("master_deck", Serializer.cardsToJson(p.masterDeck.group, false));

        // 战斗信息
        JsonArray handJson = Serializer.cardsToJson(p.hand.group, inCombat);
        JsonArray drawJson = Serializer.cardsToJson(p.drawPile.group, false);
        JsonArray discardJson = Serializer.cardsToJson(p.discardPile.group, false);
        JsonArray exhaustJson = Serializer.cardsToJson(p.exhaustPile.group, false);
        JsonArray monstersJson = Serializer.monstersToJson(room.monsters);

        // 向后兼容顶层字段
        root.add("hand", handJson);
        root.addProperty("drawPileCount", p.drawPile.size());
        root.addProperty("discardPileCount", p.discardPile.size());
        root.addProperty("exhaustPileCount", p.exhaustPile.size());
        root.add("monsters", monstersJson);

        if (inCombat) {
            JsonObject combatObj = new JsonObject();
            combatObj.addProperty("turn", GameActionManager.turn);
            combatObj.add("hand", handJson);
            combatObj.add("draw_pile", drawJson);
            combatObj.add("discard_pile", discardJson);
            combatObj.add("exhaust_pile", exhaustJson);
            combatObj.add("monsters", monstersJson);
            root.add("combat", combatObj);
        }

        // 地图信息
        root.add("map", Serializer.mapToJson());

        // 当前界面专属状态
        root.add("screen_state", buildScreenState(screenType, room));
        return root;
    }

    private static JsonArray buildAvailableCommands(boolean inGame, String screenType) {
        JsonArray cmds = new JsonArray();
        cmds.add("get_state");
        if (!inGame) {
            cmds.add("start_run");
            return cmds;
        }
        switch (screenType) {
            case "COMBAT":
                cmds.add("play_card");
                cmds.add("use_potion");
                cmds.add("discard_potion");
                cmds.add("end_turn");
                break;
            case "HAND_SELECT":
                cmds.add("choose_hand_cards");
                break;
            case "GRID":
                cmds.add("choose_grid_cards");
                if (isCancelVisible()) {
                    cmds.add("cancel");
                }
                break;
            case "COMBAT_REWARD":
                cmds.add("claim_reward");
                if (isProceedVisible()) {
                    cmds.add("proceed");
                }
                break;
            case "CARD_REWARD":
                cmds.add("choose_card_reward");
                cmds.add("skip_card_reward");
                break;
            case "BOSS_REWARD":
                cmds.add("choose_boss_relic");
                cmds.add("skip_boss_relic");
                break;
            case "MAP":
                cmds.add("choose_map_node");
                if (isCancelVisible()) {
                    cmds.add("cancel");
                }
                break;
            case "EVENT":
                cmds.add("choose_event");
                if (isProceedVisible()) {
                    cmds.add("proceed");
                }
                break;
            case "REST":
                cmds.add("choose_campfire");
                if (isProceedVisible()) {
                    cmds.add("proceed");
                }
                break;
            case "SHOP_ROOM":
                cmds.add("open_shop");
                if (isProceedVisible()) {
                    cmds.add("proceed");
                }
                break;
            case "SHOP":
                cmds.add("shop_buy");
                cmds.add("shop_purge");
                cmds.add("cancel");
                break;
            case "TREASURE":
                cmds.add("open_chest");
                if (isProceedVisible()) {
                    cmds.add("proceed");
                }
                break;
            case "DEATH":
            case "VICTORY":
                cmds.add("return_to_menu");
                break;
            default:
                if (isProceedVisible()) {
                    cmds.add("proceed");
                }
                if (isCancelVisible()) {
                    cmds.add("cancel");
                }
                break;
        }
        return cmds;
    }

    @SuppressWarnings("unchecked")
    private static JsonObject buildScreenState(String screenType, AbstractRoom room) {
        JsonObject ss = new JsonObject();
        switch (screenType) {
            case "HAND_SELECT": {
                HandCardSelectScreen hs = AbstractDungeon.handCardSelectScreen;
                ss.addProperty("num_cards", hs.numCardsToSelect);
                ss.addProperty("can_pick_zero", hs.canPickZero);
                ss.addProperty("up_to", hs.upTo);
                ss.addProperty("any_number", ReflectionUtil.getField(hs, HandCardSelectScreen.class, "anyNumber", Boolean.FALSE));
                ss.addProperty("for_upgrade", ReflectionUtil.getField(hs, HandCardSelectScreen.class, "forUpgrade", Boolean.FALSE));
                ss.addProperty("for_transform", ReflectionUtil.getField(hs, HandCardSelectScreen.class, "forTransform", Boolean.FALSE));
                ss.addProperty("reason", hs.selectionReason != null ? hs.selectionReason : "");
                ss.add("selected_cards", Serializer.cardsToJson(hs.selectedCards.group, false));
                ss.add("hand_cards", Serializer.cardsToJson(AbstractDungeon.player.hand.group, false));
                break;
            }
            case "GRID": {
                GridCardSelectScreen gs = AbstractDungeon.gridSelectScreen;
                ss.addProperty("num_cards", ReflectionUtil.getField(gs, GridCardSelectScreen.class, "numCards", 1));
                ss.addProperty("any_number", gs.anyNumber);
                ss.addProperty("for_upgrade", gs.forUpgrade);
                ss.addProperty("for_transform", gs.forTransform);
                ss.addProperty("for_purge", gs.forPurge);
                ss.addProperty("confirm_up", gs.confirmScreenUp);
                ss.addProperty("can_cancel", ReflectionUtil.getField(gs, GridCardSelectScreen.class, "canCancel", Boolean.FALSE));
                ss.add("cards", gs.targetGroup != null ? Serializer.cardsToJson(gs.targetGroup.group, false) : new JsonArray());
                ss.add("selected_cards", Serializer.cardsToJson(gs.selectedCards, false));
                break;
            }
            case "COMBAT_REWARD": {
                JsonArray rewards = new JsonArray();
                List<RewardItem> list = AbstractDungeon.combatRewardScreen.rewards;
                for (int i = 0; i < list.size(); i++) {
                    RewardItem item = list.get(i);
                    JsonObject rObj = new JsonObject();
                    rObj.addProperty("index", i);
                    rObj.addProperty("type", item.type != null ? item.type.name() : "UNKNOWN");
                    rObj.addProperty("text", item.text != null ? item.text : "");
                    if (item.type == RewardItem.RewardType.GOLD || item.type == RewardItem.RewardType.STOLEN_GOLD) {
                        rObj.addProperty("gold", item.goldAmt + item.bonusGold);
                    } else if (item.type == RewardItem.RewardType.RELIC && item.relic != null) {
                        rObj.addProperty("relic_id", item.relic.relicId);
                        rObj.addProperty("relic_name", item.relic.name);
                    } else if (item.type == RewardItem.RewardType.POTION && item.potion != null) {
                        rObj.addProperty("potion_id", item.potion.ID);
                        rObj.addProperty("potion_name", item.potion.name);
                    }
                    rewards.add(rObj);
                }
                ss.add("rewards", rewards);
                break;
            }
            case "CARD_REWARD": {
                CardRewardScreen crs = AbstractDungeon.cardRewardScreen;
                ss.add("cards", Serializer.cardsToJson(crs.rewardGroup, false));
                SkipCardButton skipBtn = ReflectionUtil.getField(crs, CardRewardScreen.class, "skipButton", null);
                SingingBowlButton bowlBtn = ReflectionUtil.getField(crs, CardRewardScreen.class, "bowlButton", null);
                boolean skipHidden = skipBtn == null || ReflectionUtil.getField(skipBtn, SkipCardButton.class, "isHidden", Boolean.TRUE);
                boolean bowlHidden = bowlBtn == null || ReflectionUtil.getField(bowlBtn, SingingBowlButton.class, "isHidden", Boolean.TRUE);
                ss.addProperty("skip_available", !skipHidden);
                ss.addProperty("bowl_available", !bowlHidden);
                ss.addProperty("is_discovery", ReflectionUtil.getField(crs, CardRewardScreen.class, "discovery", Boolean.FALSE));
                ss.addProperty("is_choose_one", ReflectionUtil.getField(crs, CardRewardScreen.class, "chooseOne", Boolean.FALSE));
                break;
            }
            case "BOSS_REWARD": {
                ss.add("relics", Serializer.relicsToJson(AbstractDungeon.bossRelicScreen.relics));
                break;
            }
            case "EVENT": {
                AbstractEvent event = room.event;
                if (event != null) {
                    ss.addProperty("event_class", event.getClass().getSimpleName());
                    boolean genericShow = ReflectionUtil.getField(null, GenericEventDialog.class, "show", Boolean.FALSE);
                    List<LargeDialogOptionButton> opts = genericShow && event.imageEventText != null && !event.imageEventText.optionList.isEmpty()
                            ? event.imageEventText.optionList
                            : RoomEventDialog.optionList;
                    JsonArray optArr = new JsonArray();
                    for (int i = 0; i < opts.size(); i++) {
                        LargeDialogOptionButton btn = opts.get(i);
                        JsonObject o = new JsonObject();
                        o.addProperty("index", i);
                        o.addProperty("label", btn.msg != null ? btn.msg : "");
                        o.addProperty("disabled", btn.isDisabled);
                        optArr.add(o);
                    }
                    ss.add("options", optArr);
                }
                break;
            }
            case "REST": {
                if (room instanceof RestRoom && ((RestRoom) room).campfireUI != null) {
                    CampfireUI ui = ((RestRoom) room).campfireUI;
                    ss.addProperty("has_rested", ui.somethingSelected);
                    ArrayList<AbstractCampfireOption> buttons = ReflectionUtil.getField(ui, CampfireUI.class, "buttons", new ArrayList<>());
                    JsonArray optArr = new JsonArray();
                    for (int i = 0; i < buttons.size(); i++) {
                        AbstractCampfireOption opt = buttons.get(i);
                        JsonObject o = new JsonObject();
                        o.addProperty("index", i);
                        o.addProperty("key", opt.getClass().getSimpleName());
                        o.addProperty("usable", opt.usable);
                        optArr.add(o);
                    }
                    ss.add("options", optArr);
                }
                break;
            }
            case "SHOP_ROOM": {
                ss.addProperty("merchant_present", room instanceof ShopRoom && ((ShopRoom) room).merchant != null);
                break;
            }
            case "SHOP": {
                ShopScreen shop = AbstractDungeon.shopScreen;
                JsonArray colored = new JsonArray();
                for (int i = 0; i < shop.coloredCards.size(); i++) {
                    AbstractCard c = shop.coloredCards.get(i);
                    JsonObject cj = Serializer.cardToJson(c, i, false, AbstractDungeon.player, null);
                    cj.addProperty("price", c.price);
                    colored.add(cj);
                }
                JsonArray colorless = new JsonArray();
                for (int i = 0; i < shop.colorlessCards.size(); i++) {
                    AbstractCard c = shop.colorlessCards.get(i);
                    JsonObject cj = Serializer.cardToJson(c, i, false, AbstractDungeon.player, null);
                    cj.addProperty("price", c.price);
                    colorless.add(cj);
                }
                ArrayList<StoreRelic> sRelics = ReflectionUtil.getField(shop, ShopScreen.class, "relics", new ArrayList<>());
                JsonArray relicsArr = new JsonArray();
                for (int i = 0; i < sRelics.size(); i++) {
                    StoreRelic sr = sRelics.get(i);
                    JsonObject rj = new JsonObject();
                    rj.addProperty("index", i);
                    rj.addProperty("purchased", sr.isPurchased);
                    rj.addProperty("price", sr.price);
                    if (sr.relic != null) {
                        rj.addProperty("id", sr.relic.relicId);
                        rj.addProperty("name", sr.relic.name);
                    }
                    relicsArr.add(rj);
                }
                ArrayList<StorePotion> sPotions = ReflectionUtil.getField(shop, ShopScreen.class, "potions", new ArrayList<>());
                JsonArray potionsArr = new JsonArray();
                for (int i = 0; i < sPotions.size(); i++) {
                    StorePotion sp = sPotions.get(i);
                    JsonObject pj = new JsonObject();
                    pj.addProperty("index", i);
                    pj.addProperty("purchased", sp.isPurchased);
                    pj.addProperty("price", sp.price);
                    if (sp.potion != null) {
                        pj.addProperty("id", sp.potion.ID);
                        pj.addProperty("name", sp.potion.name);
                    }
                    potionsArr.add(pj);
                }
                ss.add("colored_cards", colored);
                ss.add("colorless_cards", colorless);
                ss.add("relics", relicsArr);
                ss.add("potions", potionsArr);
                ss.addProperty("purge_available", shop.purgeAvailable);
                ss.addProperty("purge_cost", ShopScreen.actualPurgeCost);
                break;
            }
            case "TREASURE": {
                boolean isOpen = false;
                if (room instanceof TreasureRoom && ((TreasureRoom) room).chest != null) {
                    isOpen = ((TreasureRoom) room).chest.isOpen;
                } else if (room instanceof TreasureRoomBoss && ((TreasureRoomBoss) room).chest != null) {
                    isOpen = ((TreasureRoomBoss) room).chest.isOpen;
                }
                ss.addProperty("chest_open", isOpen);
                break;
            }
            case "DEATH":
            case "VICTORY": {
                ss.addProperty("victory", "VICTORY".equals(screenType));
                ss.addProperty("floor", AbstractDungeon.floorNum);
                break;
            }
            default:
                break;
        }
        return ss;
    }
}
