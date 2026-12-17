package com.afkoptimizer;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

public class AfkTimerOverlay extends Overlay
{
    private final Client client;
    private final AfkTimerPlugin plugin;

    @Inject
    public AfkTimerOverlay(Client client, AfkTimerPlugin plugin)
    {
        this.client = client;
        this.plugin = plugin;
        setPosition(OverlayPosition.DYNAMIC);
        setLayer(OverlayLayer.ABOVE_WIDGETS);
    }

    @Override
    public Dimension render(Graphics2D graphics)
    {
        String displayText = plugin.getOverlayText();

        if (displayText == null)
        {
            return null;
        }

        int width = client.getCanvasWidth();
        int height = client.getCanvasHeight();

        // Pantalla completa en negro al 80% de opacidad (255 * 0.80 = 204)
        graphics.setColor(new Color(0, 0, 0, 204));
        graphics.fillRect(0, 0, width, height);

        Font font = FontManager.getRunescapeBoldFont().deriveFont(Font.BOLD, 72f);
        graphics.setFont(font);

        FontMetrics metrics = graphics.getFontMetrics(font);
        int x = (width - metrics.stringWidth(displayText)) / 2;
        int y = ((height - metrics.getHeight()) / 2) + metrics.getAscent();

        graphics.setColor(Color.BLACK);
        graphics.drawString(displayText, x + 3, y + 3);

        graphics.setColor(plugin.isAlmostDone() ? Color.RED : Color.WHITE);
        graphics.drawString(displayText, x, y);

        return new Dimension(width, height);
    }
}
