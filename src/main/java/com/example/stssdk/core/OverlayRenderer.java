package com.example.stssdk.core;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.helpers.FontHelper;
import com.megacrit.cardcrawl.helpers.ImageMaster;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 游戏内轻量 AI 状态悬浮 HUD（配合外部 Web 看板构成双层可视化）。
 * Python 端可通过 POST /api/overlay 实时推送预测胜率、Top 动作或调试信息。
 */
public final class OverlayRenderer {
    private static volatile List<String> lines = Collections.emptyList();
    private static volatile boolean visible = false;
    private static final Color BG_COLOR = new Color(0.05F, 0.07F, 0.12F, 0.72F);
    private static final Color HEADER_COLOR = new Color(0.45F, 0.92F, 1.0F, 1.0F);
    private static final Color TEXT_COLOR = new Color(0.95F, 0.95F, 0.95F, 1.0F);

    private OverlayRenderer() {
    }

    public static void setLines(List<String> newLines) {
        if (newLines == null || newLines.isEmpty()) {
            lines = Collections.emptyList();
            visible = false;
        } else {
            lines = Collections.unmodifiableList(new ArrayList<>(newLines));
            visible = true;
        }
    }

    public static void clear() {
        lines = Collections.emptyList();
        visible = false;
    }

    public static boolean isVisible() {
        return visible;
    }

    public static void render(SpriteBatch sb) {
        List<String> snapshot = lines;
        if (!visible || snapshot.isEmpty() || sb == null) {
            return;
        }

        float scale = Settings.scale;
        float padX = 14.0F * scale;
        float padY = 12.0F * scale;
        float lineHeight = 26.0F * scale;
        float boxWidth = 420.0F * scale;
        float boxHeight = padY * 2.0F + snapshot.size() * lineHeight;

        float x = 24.0F * scale;
        float topY = Settings.HEIGHT - 110.0F * scale;
        float bottomY = topY - boxHeight;

        Color prevColor = sb.getColor().cpy();
        sb.setColor(BG_COLOR);
        sb.draw(ImageMaster.WHITE_SQUARE_IMG, x, bottomY, boxWidth, boxHeight);
        sb.setColor(Color.WHITE);

        float textY = topY - padY;
        for (int i = 0; i < snapshot.size(); i++) {
            String line = snapshot.get(i);
            Color color = (i == 0) ? HEADER_COLOR : TEXT_COLOR;
            FontHelper.renderFontLeftTopAligned(
                    sb,
                    FontHelper.tipBodyFont,
                    line,
                    x + padX,
                    textY - i * lineHeight,
                    color
            );
        }
        sb.setColor(prevColor);
    }
}
