package com.example.stssdk.action;

import com.megacrit.cardcrawl.actions.AbstractGameAction;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * 原生结束回合动作：调用 EndTurnButton.disable(true) 走与人工点击完全一致的回合结束管线。
 */
public class EndTurnAction extends AbstractGameAction {
    private static final Logger logger = LogManager.getLogger(EndTurnAction.class);

    public static boolean triggerNativeEndTurn() {
        if (AbstractDungeon.player == null || AbstractDungeon.getCurrRoom() == null) {
            return false;
        }
        if (AbstractDungeon.getCurrRoom().phase != AbstractRoom.RoomPhase.COMBAT) {
            return false;
        }
        if (AbstractDungeon.isScreenUp || AbstractDungeon.actionManager == null || AbstractDungeon.actionManager.turnHasEnded) {
            return false;
        }
        if (AbstractDungeon.overlayMenu == null || !AbstractDungeon.overlayMenu.endTurnButton.enabled) {
            return false;
        }
        AbstractDungeon.overlayMenu.endTurnButton.disable(true);
        logger.info("[STSSDK] Triggered native end turn");
        return true;
    }

    @Override
    public void update() {
        triggerNativeEndTurn();
        this.isDone = true;
    }
}
