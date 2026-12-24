package com.example.stssdk.action;

import com.megacrit.cardcrawl.actions.AbstractGameAction;
import com.megacrit.cardcrawl.cards.AbstractCard;
import com.megacrit.cardcrawl.cards.CardQueueItem;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.monsters.AbstractMonster;
import com.megacrit.cardcrawl.monsters.MonsterGroup;
import com.megacrit.cardcrawl.ui.panels.EnergyPanel;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * 原生管线出牌工具/动作类：
 * 彻底修复了原实现中错用能量字段、强行取消升级、误调 triggerOnScry、复制临时卡进弃牌堆等严重 Bug，
 * 严格使用 canUse 校验并通过 CardQueueItem 交由游戏原生引擎执行。
 */
public class PlayCardByUuidAction extends AbstractGameAction {
    private static final Logger logger = LogManager.getLogger(PlayCardByUuidAction.class);

    private final Integer cardIndex;
    private final String uuid;
    private final Integer targetIndex;
    private final String targetId;
    private ActionResult result;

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

    public PlayCardByUuidAction(String uuid) {
        this(null, uuid, null, null);
    }

    public PlayCardByUuidAction(String uuid, String targetId) {
        this(null, uuid, null, targetId);
    }

    public PlayCardByUuidAction(Integer cardIndex, String uuid, Integer targetIndex, String targetId) {
        this.cardIndex = cardIndex;
        this.uuid = uuid;
        this.targetIndex = targetIndex;
        this.targetId = targetId;
    }

    public ActionResult getResult() {
        return result;
    }

    /**
     * 在游戏主线程同步执行严格校验与原生 CardQueueItem 入队。
     */
    public ActionResult executeNow() {
        AbstractPlayer p = AbstractDungeon.player;
        if (p == null) {
            return fail("NO_PLAYER", "Player is null");
        }
        if (AbstractDungeon.getCurrRoom() == null || AbstractDungeon.getCurrRoom().monsters == null) {
            return fail("NOT_IN_COMBAT", "Not currently in a combat room");
        }

        // 1. 定位手牌（优先按索引，兼容按 UUID）
        AbstractCard cardToPlay = null;
        if (cardIndex != null) {
            if (cardIndex < 0 || cardIndex >= p.hand.group.size()) {
                return fail("INVALID_CARD_INDEX", "Card index out of range: " + cardIndex + " (hand size: " + p.hand.group.size() + ")");
            }
            cardToPlay = p.hand.group.get(cardIndex);
        } else if (uuid != null && !uuid.isEmpty()) {
            for (AbstractCard c : p.hand.group) {
                if (c.uuid != null && c.uuid.toString().equals(uuid)) {
                    cardToPlay = c;
                    break;
                }
            }
            if (cardToPlay == null) {
                return fail("CARD_NOT_FOUND", "Card with UUID not found in hand: " + uuid);
            }
        } else {
            return fail("MISSING_CARD_SELECTOR", "Must provide card_index or uuid");
        }

        // 2. 判定目标（严格校验，绝不静默随机替换非法目标）
        boolean requiresTarget = cardToPlay.target == AbstractCard.CardTarget.ENEMY
                || cardToPlay.target == AbstractCard.CardTarget.SELF_AND_ENEMY;
        AbstractMonster target = null;
        if (requiresTarget) {
            MonsterGroup group = AbstractDungeon.getCurrRoom().monsters;
            if (targetIndex != null) {
                if (targetIndex < 0 || targetIndex >= group.monsters.size()) {
                    return fail("INVALID_TARGET_INDEX", "Monster index out of range: " + targetIndex);
                }
                AbstractMonster m = group.monsters.get(targetIndex);
                if (m == null || m.isDeadOrEscaped() || m.halfDead) {
                    return fail("TARGET_NOT_ALIVE", "Monster at index " + targetIndex + " is dead, escaped, or half-dead");
                }
                target = m;
            } else if (targetId != null && !targetId.isEmpty()) {
                for (AbstractMonster m : group.monsters) {
                    if (m != null && !m.isDeadOrEscaped() && !m.halfDead && targetId.equals(m.id)) {
                        target = m;
                        break;
                    }
                }
                if (target == null) {
                    return fail("TARGET_NOT_FOUND", "No alive targetable monster found with id: " + targetId);
                }
            } else {
                return fail("MISSING_TARGET", "Card " + cardToPlay.cardID + " requires a target (provide target_index or targetId)");
            }
        }

        // 3. 刷新卡牌动态数值并使用游戏原生规则校验是否合法打出
        if (target != null) {
            cardToPlay.calculateCardDamage(target);
        } else {
            cardToPlay.applyPowers();
        }

        if (!cardToPlay.canUse(p, target)) {
            int availEnergy = EnergyPanel.totalCount;
            String reason = cardToPlay.cantUseMessage != null && !cardToPlay.cantUseMessage.isEmpty()
                    ? cardToPlay.cantUseMessage
                    : ("Cannot play " + cardToPlay.cardID + " (costForTurn=" + cardToPlay.costForTurn + ", energy=" + availEnergy + ")");
            return fail("CARD_NOT_PLAYABLE", reason);
        }

        // 4. 走游戏原生 CardQueueItem 管线（完整保留升级、消耗、能力、X费、遗物/能力钩子）
        int energyOnUse = EnergyPanel.getCurrentEnergy();
        AbstractDungeon.actionManager.cardQueue.add(
                new CardQueueItem(cardToPlay, target, energyOnUse, false, false)
        );
        logger.info("[STSSDK] Queued native CardQueueItem: {} (uuid={}, target={}, energy={})",
                cardToPlay.cardID, cardToPlay.uuid, target != null ? target.id : "NONE", energyOnUse);

        result = new ActionResult(true, null, "Card queued natively: " + cardToPlay.cardID);
        return result;
    }

    private ActionResult fail(String code, String msg) {
        logger.warn("[STSSDK] PlayCard rejected [{}]: {}", code, msg);
        result = new ActionResult(false, code, msg);
        return result;
    }

    @Override
    public void update() {
        executeNow();
        this.isDone = true;
    }
}
