package com.example.stssdk.action;

import com.megacrit.cardcrawl.actions.AbstractGameAction;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.core.AbstractCreature;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.monsters.AbstractMonster;
import com.megacrit.cardcrawl.monsters.MonsterGroup;
import com.megacrit.cardcrawl.potions.AbstractPotion;
import com.megacrit.cardcrawl.potions.PotionSlot;
import com.megacrit.cardcrawl.relics.AbstractRelic;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * 原生药水使用/丢弃工具：
 * 1. 使用 topPanel.destroyPotion(slot) 保持定长药水槽位不被破坏；
 * 2. 支持投掷类药水指定敌方目标（targetIndex / targetId）；
 * 3. 校验空槽与 canUse()，并正确触发遗物 onUsePotion() 钩子。
 */
public class UsePotionAction extends AbstractGameAction {
    private static final Logger logger = LogManager.getLogger(UsePotionAction.class);

    private final String potionId;
    private final Integer slotIndex;
    private final Integer targetIndex;
    private final String targetId;
    private final boolean discardOnly;

    public static class ActionResult {
        public final boolean success;
        public final String errorCode;
        public final String message;

        public ActionResult(boolean success, String errorCode, String message) {
            this.success = success;
            this.errorCode = errorCode;
            this.message = message;
        }
    }

    public UsePotionAction(String potionId) {
        this(potionId, null, null, null, false);
    }

    public UsePotionAction(int slotIndex) {
        this(null, slotIndex, null, null, false);
    }

    public UsePotionAction(String potionId, Integer slotIndex, Integer targetIndex, String targetId, boolean discardOnly) {
        this.potionId = potionId;
        this.slotIndex = slotIndex;
        this.targetIndex = targetIndex;
        this.targetId = targetId;
        this.discardOnly = discardOnly;
    }

    public ActionResult executeNow() {
        AbstractPlayer p = AbstractDungeon.player;
        if (p == null) {
            return new ActionResult(false, "NO_PLAYER", "Player is null");
        }

        AbstractPotion potion = null;
        int resolvedSlot = -1;
        if (slotIndex != null) {
            if (slotIndex < 0 || slotIndex >= p.potions.size()) {
                return new ActionResult(false, "INVALID_SLOT", "Potion slot out of range: " + slotIndex);
            }
            potion = p.potions.get(slotIndex);
            resolvedSlot = slotIndex;
        } else if (potionId != null && !potionId.isEmpty()) {
            for (int i = 0; i < p.potions.size(); i++) {
                AbstractPotion candidate = p.potions.get(i);
                if (candidate != null && !(candidate instanceof PotionSlot) && potionId.equals(candidate.ID)) {
                    potion = candidate;
                    resolvedSlot = i;
                    break;
                }
            }
            if (potion == null) {
                return new ActionResult(false, "POTION_NOT_FOUND", "No potion found with id: " + potionId);
            }
        } else {
            return new ActionResult(false, "MISSING_POTION_SELECTOR", "Must provide slot_index/slotIndex or potion_id/potionId");
        }

        if (potion == null || potion instanceof PotionSlot || "Potion Slot".equals(potion.ID)) {
            return new ActionResult(false, "EMPTY_POTION_SLOT", "Potion slot " + resolvedSlot + " is empty");
        }

        if (discardOnly) {
            if (!potion.canDiscard()) {
                return new ActionResult(false, "CANNOT_DISCARD", "Potion cannot be discarded right now: " + potion.ID);
            }
            AbstractDungeon.topPanel.destroyPotion(resolvedSlot);
            logger.info("[STSSDK] Discarded potion {} at slot {}", potion.ID, resolvedSlot);
            return new ActionResult(true, null, "Potion discarded: " + potion.ID);
        }

        if (!potion.canUse()) {
            return new ActionResult(false, "POTION_NOT_USABLE", "Potion cannot be used right now: " + potion.ID);
        }

        AbstractCreature target = p;
        if (potion.isThrown || potion.targetRequired) {
            AbstractRoom room = AbstractDungeon.getCurrRoom();
            if (room == null || room.monsters == null) {
                return new ActionResult(false, "NOT_IN_COMBAT", "Thrown potion requires an active combat target");
            }
            MonsterGroup group = room.monsters;
            AbstractMonster monsterTarget = null;
            if (targetIndex != null) {
                if (targetIndex < 0 || targetIndex >= group.monsters.size()) {
                    return new ActionResult(false, "INVALID_TARGET_INDEX", "Monster index out of range: " + targetIndex);
                }
                AbstractMonster m = group.monsters.get(targetIndex);
                if (m == null || m.isDeadOrEscaped() || m.halfDead) {
                    return new ActionResult(false, "TARGET_NOT_ALIVE", "Monster at index " + targetIndex + " is not alive");
                }
                monsterTarget = m;
            } else if (targetId != null && !targetId.isEmpty()) {
                for (AbstractMonster m : group.monsters) {
                    if (m != null && !m.isDeadOrEscaped() && !m.halfDead && targetId.equals(m.id)) {
                        monsterTarget = m;
                        break;
                    }
                }
            }
            if (monsterTarget == null) {
                return new ActionResult(false, "MISSING_TARGET", "Potion " + potion.ID + " requires an alive monster target");
            }
            target = monsterTarget;
        }

        potion.use(target);
        for (AbstractRelic r : p.relics) {
            r.onUsePotion();
        }
        AbstractDungeon.topPanel.destroyPotion(resolvedSlot);
        AbstractDungeon.onModifyPower();
        logger.info("[STSSDK] Used potion {} at slot {} on target {}", potion.ID, resolvedSlot, target.name);
        return new ActionResult(true, null, "Potion used: " + potion.ID);
    }

    @Override
    public void update() {
        executeNow();
        this.isDone = true;
    }
}
