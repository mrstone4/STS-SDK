package com.example.stssdk.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.megacrit.cardcrawl.cards.AbstractCard;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.map.MapEdge;
import com.megacrit.cardcrawl.map.MapRoomNode;
import com.megacrit.cardcrawl.monsters.AbstractMonster;
import com.megacrit.cardcrawl.monsters.MonsterGroup;
import com.megacrit.cardcrawl.orbs.AbstractOrb;
import com.megacrit.cardcrawl.potions.AbstractPotion;
import com.megacrit.cardcrawl.potions.PotionSlot;
import com.megacrit.cardcrawl.powers.AbstractPower;
import com.megacrit.cardcrawl.relics.AbstractRelic;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.List;

/**
 * 面向 Sim-to-Real 的完整游戏对象序列化工具。
 * 所有对象均以英文原始 ID 为核心主键，并在异常时记录明确日志而不是静默吞掉。
 */
public final class Serializer {
    private static final Logger logger = LogManager.getLogger(Serializer.class);

    private Serializer() {
    }

    public static JsonArray cardsToJson(List<AbstractCard> cards) {
        return cardsToJson(cards, false);
    }

    /**
     * 将卡牌列表序列化为 JSON 数组。
     *
     * @param cards         卡牌列表
     * @param evaluateInHand 是否评估手牌实时可打出状态（canUse）
     */
    public static JsonArray cardsToJson(List<AbstractCard> cards, boolean evaluateInHand) {
        JsonArray arr = new JsonArray();
        if (cards == null) {
            return arr;
        }
        AbstractPlayer p = AbstractDungeon.player;
        AbstractMonster sampleTarget = evaluateInHand ? findFirstAliveMonster() : null;

        for (int i = 0; i < cards.size(); i++) {
            AbstractCard c = cards.get(i);
            if (c == null) {
                continue;
            }
            try {
                JsonObject obj = cardToJson(c, i, evaluateInHand, p, sampleTarget);
                arr.add(obj);
            } catch (Exception e) {
                logger.error("[STSSDK] Failed to serialize card at index {} ({})", i, c.cardID, e);
                JsonObject err = new JsonObject();
                err.addProperty("index", i);
                err.addProperty("id", c.cardID);
                err.addProperty("serialization_error", e.getMessage());
                arr.add(err);
            }
        }
        return arr;
    }

    public static JsonObject cardToJson(AbstractCard c, int index, boolean evaluateInHand, AbstractPlayer p, AbstractMonster sampleTarget) {
        JsonObject obj = new JsonObject();
        obj.addProperty("index", index);
        obj.addProperty("uuid", c.uuid != null ? c.uuid.toString() : "");
        obj.addProperty("id", c.cardID);
        obj.addProperty("name", c.name);
        obj.addProperty("cost", c.cost);
        obj.addProperty("cost_for_turn", c.costForTurn);
        obj.addProperty("free_to_play_once", c.freeToPlayOnce);
        obj.addProperty("type", c.type != null ? c.type.name() : "UNKNOWN");
        obj.addProperty("rarity", c.rarity != null ? c.rarity.name() : "UNKNOWN");
        obj.addProperty("target", c.target != null ? c.target.name() : "NONE");
        obj.addProperty("upgraded", c.upgraded);
        obj.addProperty("times_upgraded", c.timesUpgraded);
        obj.addProperty("damage", c.damage);
        obj.addProperty("base_damage", c.baseDamage);
        obj.addProperty("block", c.block);
        obj.addProperty("base_block", c.baseBlock);
        obj.addProperty("magic_number", c.magicNumber);
        obj.addProperty("base_magic_number", c.baseMagicNumber);
        obj.addProperty("misc", c.misc);
        obj.addProperty("exhaust", c.exhaust || c.exhaustOnUseOnce);
        obj.addProperty("ethereal", c.isEthereal);
        obj.addProperty("retain", c.retain || c.selfRetain);
        obj.addProperty("innate", c.isInnate);
        obj.addProperty("is_strike", c.hasTag(AbstractCard.CardTags.STRIKE));

        boolean requiresTarget = c.target == AbstractCard.CardTarget.ENEMY
                || c.target == AbstractCard.CardTarget.SELF_AND_ENEMY;
        obj.addProperty("requires_target", requiresTarget);

        if (evaluateInHand && p != null && AbstractDungeon.getCurrRoom() != null
                && AbstractDungeon.getCurrRoom().phase == AbstractRoom.RoomPhase.COMBAT) {
            boolean playable;
            if (requiresTarget) {
                playable = sampleTarget != null && c.canUse(p, sampleTarget);
            } else {
                playable = c.canUse(p, null);
            }
            obj.addProperty("is_playable", playable);
            obj.addProperty("has_enough_energy", c.hasEnoughEnergy());
        }
        return obj;
    }

    public static JsonArray powersToJson(List<AbstractPower> powers) {
        JsonArray arr = new JsonArray();
        if (powers == null) {
            return arr;
        }
        for (AbstractPower pw : powers) {
            if (pw == null) {
                continue;
            }
            try {
                JsonObject obj = new JsonObject();
                obj.addProperty("id", pw.ID);
                obj.addProperty("name", pw.name);
                obj.addProperty("amount", pw.amount);
                obj.addProperty("type", pw.type != null ? pw.type.name() : "BUFF");
                arr.add(obj);
            } catch (Exception e) {
                logger.error("[STSSDK] Failed to serialize power {}", pw.ID, e);
            }
        }
        return arr;
    }

    public static JsonArray orbsToJson(List<AbstractOrb> orbs) {
        JsonArray arr = new JsonArray();
        if (orbs == null) {
            return arr;
        }
        for (int i = 0; i < orbs.size(); i++) {
            AbstractOrb orb = orbs.get(i);
            if (orb == null) {
                continue;
            }
            try {
                JsonObject obj = new JsonObject();
                obj.addProperty("index", i);
                obj.addProperty("id", orb.ID);
                obj.addProperty("name", orb.name);
                obj.addProperty("evoke_amount", orb.evokeAmount);
                obj.addProperty("passive_amount", orb.passiveAmount);
                arr.add(obj);
            } catch (Exception e) {
                logger.error("[STSSDK] Failed to serialize orb at index {}", i, e);
            }
        }
        return arr;
    }

    public static JsonArray relicsToJson(List<AbstractRelic> relics) {
        JsonArray arr = new JsonArray();
        if (relics == null) {
            return arr;
        }
        for (int i = 0; i < relics.size(); i++) {
            AbstractRelic r = relics.get(i);
            if (r == null) {
                continue;
            }
            try {
                JsonObject obj = new JsonObject();
                obj.addProperty("index", i);
                obj.addProperty("id", r.relicId);
                obj.addProperty("name", r.name);
                obj.addProperty("counter", r.counter);
                obj.addProperty("tier", r.tier != null ? r.tier.name() : "UNKNOWN");
                obj.addProperty("description", r.description);
                arr.add(obj);
            } catch (Exception e) {
                logger.error("[STSSDK] Failed to serialize relic {}", r.relicId, e);
            }
        }
        return arr;
    }

    public static JsonArray potionsToJson(List<AbstractPotion> potions) {
        JsonArray arr = new JsonArray();
        if (potions == null) {
            return arr;
        }
        for (int i = 0; i < potions.size(); i++) {
            AbstractPotion p = potions.get(i);
            if (p == null) {
                continue;
            }
            try {
                boolean isEmpty = (p instanceof PotionSlot) || "Potion Slot".equals(p.ID);
                JsonObject obj = new JsonObject();
                obj.addProperty("slot", i);
                obj.addProperty("is_empty", isEmpty);
                obj.addProperty("id", p.ID);
                obj.addProperty("name", p.name);
                obj.addProperty("description", p.description);
                obj.addProperty("is_thrown", p.isThrown);
                obj.addProperty("target_required", p.targetRequired);
                obj.addProperty("can_use", !isEmpty && p.canUse());
                obj.addProperty("can_discard", !isEmpty && p.canDiscard());
                arr.add(obj);
            } catch (Exception e) {
                logger.error("[STSSDK] Failed to serialize potion at slot {}", i, e);
            }
        }
        return arr;
    }

    public static JsonArray monstersToJson(MonsterGroup monsters) {
        JsonArray arr = new JsonArray();
        if (monsters == null || monsters.monsters == null) {
            return arr;
        }
        for (int i = 0; i < monsters.monsters.size(); i++) {
            AbstractMonster m = monsters.monsters.get(i);
            if (m == null) {
                continue;
            }
            try {
                JsonObject obj = new JsonObject();
                obj.addProperty("index", i);
                obj.addProperty("id", m.id);
                obj.addProperty("name", m.name);
                obj.addProperty("hp", m.currentHealth);
                obj.addProperty("max_hp", m.maxHealth);
                obj.addProperty("block", m.currentBlock);
                // 兼容旧字段名
                obj.addProperty("currentHp", m.currentHealth);
                obj.addProperty("maxHp", m.maxHealth);
                obj.addProperty("currentBlock", m.currentBlock);

                boolean isDead = m.isDeadOrEscaped();
                obj.addProperty("is_dead", isDead);
                obj.addProperty("isDead", isDead);
                obj.addProperty("half_dead", m.halfDead);
                obj.addProperty("is_escaping", m.isEscaping);
                obj.addProperty("isEscaped", m.isEscaping);
                obj.addProperty("is_targetable", !isDead && !m.halfDead);

                if (m.intent != null) {
                    obj.addProperty("intent", m.intent.name());
                } else {
                    obj.addProperty("intent", "UNKNOWN");
                }
                boolean isAttackIntent = m.intent == AbstractMonster.Intent.ATTACK
                        || m.intent == AbstractMonster.Intent.ATTACK_BUFF
                        || m.intent == AbstractMonster.Intent.ATTACK_DEBUFF
                        || m.intent == AbstractMonster.Intent.ATTACK_DEFEND;
                int intentDmg = 0;
                int intentBaseDmg = 0;
                int intentHits = 0;
                boolean isMultiDmg = false;
                if (isAttackIntent) {
                    intentDmg = Math.max(0, m.getIntentDmg());
                    intentBaseDmg = Math.max(0, m.getIntentBaseDmg());
                    isMultiDmg = ReflectionUtil.getField(m, AbstractMonster.class, "isMultiDmg", Boolean.FALSE);
                    int multiAmt = ReflectionUtil.getField(m, AbstractMonster.class, "intentMultiAmt", 0);
                    intentHits = isMultiDmg ? Math.max(1, multiAmt) : 1;
                }

                obj.addProperty("intent_dmg", intentDmg);
                obj.addProperty("intent_base_dmg", intentBaseDmg);
                obj.addProperty("intent_hits", intentHits);
                obj.addProperty("is_multi_dmg", isMultiDmg);
                obj.addProperty("move_id", m.nextMove);

                JsonArray moveHist = new JsonArray();
                if (m.moveHistory != null) {
                    for (Byte mv : m.moveHistory) {
                        if (mv != null) {
                            moveHist.add(mv.intValue());
                        }
                    }
                }
                obj.add("move_history", moveHist);

                obj.add("powers", powersToJson(m.powers));
                obj.addProperty("x", m.drawX);
                obj.addProperty("y", m.drawY);

                arr.add(obj);
            } catch (Exception e) {
                logger.error("[STSSDK] Failed to serialize monster at index {} ({})", i, m.id, e);
            }
        }
        return arr;
    }

    public static JsonObject mapToJson() {
        JsonObject mapObj = new JsonObject();
        ArrayList<ArrayList<MapRoomNode>> map = AbstractDungeon.map;
        MapRoomNode curr = AbstractDungeon.currMapNode;

        if (curr != null) {
            JsonObject currObj = new JsonObject();
            currObj.addProperty("x", curr.x);
            currObj.addProperty("y", curr.y);
            currObj.addProperty("symbol", curr.getRoomSymbol(true));
            mapObj.add("current_node", currObj);
        }

        JsonArray nextNodes = new JsonArray();
        boolean bossAvailable = false;
        if (map != null) {
            List<MapRoomNode> reachable = getReachableNextNodes();
            for (int i = 0; i < reachable.size(); i++) {
                MapRoomNode n = reachable.get(i);
                JsonObject nObj = new JsonObject();
                nObj.addProperty("index", i);
                nObj.addProperty("x", n.x);
                nObj.addProperty("y", n.y);
                nObj.addProperty("symbol", n.getRoomSymbol(true));
                nObj.addProperty("has_emerald_key", n.hasEmeraldKey);
                nextNodes.add(nObj);
            }
            bossAvailable = isBossNodeAvailable();

            JsonArray nodesArr = new JsonArray();
            for (ArrayList<MapRoomNode> row : map) {
                if (row == null) {
                    continue;
                }
                for (MapRoomNode node : row) {
                    if (node == null || !node.hasEdges()) {
                        continue;
                    }
                    JsonObject nodeJson = new JsonObject();
                    nodeJson.addProperty("x", node.x);
                    nodeJson.addProperty("y", node.y);
                    nodeJson.addProperty("symbol", node.getRoomSymbol(true));
                    nodeJson.addProperty("taken", node.taken);
                    nodeJson.addProperty("has_emerald_key", node.hasEmeraldKey);
                    JsonArray children = new JsonArray();
                    for (MapEdge edge : node.getEdges()) {
                        if (edge != null) {
                            JsonObject child = new JsonObject();
                            child.addProperty("x", edge.dstX);
                            child.addProperty("y", edge.dstY);
                            children.add(child);
                        }
                    }
                    nodeJson.add("children", children);
                    nodesArr.add(nodeJson);
                }
            }
            mapObj.add("nodes", nodesArr);
        }

        mapObj.add("next_nodes", nextNodes);
        mapObj.addProperty("boss_available", bossAvailable);
        mapObj.addProperty("boss", AbstractDungeon.bossKey != null ? AbstractDungeon.bossKey : "");
        return mapObj;
    }

    public static List<MapRoomNode> getReachableNextNodes() {
        List<MapRoomNode> result = new ArrayList<>();
        ArrayList<ArrayList<MapRoomNode>> map = AbstractDungeon.map;
        if (map == null || map.isEmpty()) {
            return result;
        }
        MapRoomNode curr = AbstractDungeon.currMapNode;
        if (curr == null || curr.y < 0 || !AbstractDungeon.firstRoomChosen) {
            ArrayList<MapRoomNode> firstRow = map.get(0);
            if (firstRow != null) {
                for (MapRoomNode n : firstRow) {
                    if (n != null && n.hasEdges()) {
                        result.add(n);
                    }
                }
            }
            return result;
        }
        int nextY = curr.y + 1;
        if (nextY >= 0 && nextY < map.size()) {
            ArrayList<MapRoomNode> nextRow = map.get(nextY);
            if (nextRow != null) {
                boolean hasWingedBoots = AbstractDungeon.player != null
                        && AbstractDungeon.player.hasRelic("WingedGreaves")
                        && AbstractDungeon.player.getRelic("WingedGreaves").counter > 0;
                for (MapRoomNode candidate : nextRow) {
                    if (candidate == null || !candidate.hasEdges()) {
                        continue;
                    }
                    if (curr.isConnectedTo(candidate) || (hasWingedBoots && curr.wingedIsConnectedTo(candidate))) {
                        result.add(candidate);
                    }
                }
            }
        }
        return result;
    }

    public static boolean isBossNodeAvailable() {
        MapRoomNode curr = AbstractDungeon.currMapNode;
        if (curr == null) {
            return false;
        }
        if (AbstractDungeon.getCurrRoom() == null || AbstractDungeon.getCurrRoom().phase != AbstractRoom.RoomPhase.COMPLETE) {
            return false;
        }
        return curr.y == 14 || ("TheEnding".equals(AbstractDungeon.id) && curr.y == 2);
    }

    private static AbstractMonster findFirstAliveMonster() {
        if (AbstractDungeon.getCurrRoom() == null || AbstractDungeon.getCurrRoom().monsters == null) {
            return null;
        }
        for (AbstractMonster m : AbstractDungeon.getCurrRoom().monsters.monsters) {
            if (m != null && !m.isDeadOrEscaped() && !m.halfDead) {
                return m;
            }
        }
        return null;
    }
}
