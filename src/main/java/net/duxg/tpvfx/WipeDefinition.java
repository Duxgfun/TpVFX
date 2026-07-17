package net.duxg.tpvfx;

import org.bukkit.Sound;

import java.util.List;

/**
 * Describes a wipe effect: a grid of colored TextDisplay tiles that appear in a
 * diagonal sweep, cover the screen, show title frames while covered, and then
 * disappear in reverse.
 *
 * tileWidth/tileHeight: the spacing between adjacent tile centers in the grid,
 * calculated using the camera vector so it stays accurate regardless of font.
 * scaleX/scaleY: scaling factors for each tile's background frame. These are
 * adjusted in-game to make the grid align correctly and avoid gaps or overlap.
 * pivotLineHeight: the unscaled text line height in blocks (default 0.25), used
 * to compensate for the TextDisplay pivot being anchored at the bottom-center
 * of the text rather than its geometric center.
 */
public record WipeDefinition(
        String id,
        int rows,
        int cols,
        double tileWidth,
        double tileHeight,
        double distance,
        float rollDegrees,
        long staggerTicks,
        long holdTicks,
        int colorRgb,
        float scaleX,
        float scaleY,
        String filler,
        List<String> titleFrames,
        long titleFrameIntervalTicks,
        Sound sound,
        float volume,
        float pitch,
        double pivotLineHeight
) {
    /** The maximum diagonal wave index, computed as $(i + j)$. */
    public int maxWave() {
        return (rows - 1) + (cols - 1);
    }
}
