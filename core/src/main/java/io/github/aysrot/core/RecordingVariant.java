// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.Locale;

/** Conservative title-based recording-variant evidence for Smart Mix. */
public final class RecordingVariant {
    private final boolean live;
    private final boolean studio;
    private final boolean slowed;
    private final boolean spedUp;
    private final boolean instrumental;
    private final boolean vocal;
    private final boolean cover;
    private final boolean remix;
    private final boolean acoustic;
    private final boolean karaoke;
    private final boolean eightD;
    private final boolean loFi;
    private final boolean remaster;
    private final boolean edit;
    private final boolean extended;
    private final boolean demo;
    private final boolean radioEdit;

    private RecordingVariant(String title) {
        String value = normalize(title);
        live = has(value, "live", "live at", "live from", "concert", "acoustic live");
        studio = has(value, "studio version", "studio recording", "official studio");
        slowed = has(value, "slowed", "slowed reverb", "slowed and reverb", "slowed with reverb");
        spedUp = has(value, "sped up", "speed up", "speeded up", "nightcore");
        instrumental = has(value, "instrumental", "instrumental version", "backing track");
        vocal = has(value, "vocal version", "with vocals", "vocals version");
        cover = has(value, "cover", "cover version", "covered by");
        remix = has(value, "remix", "re mix", "rework");
        acoustic = has(value, "acoustic", "unplugged");
        karaoke = has(value, "karaoke", "sing along");
        eightD = has(value, "8d", "8d audio");
        loFi = has(value, "lofi", "lo fi", "lo fi remix");
        remaster = has(value, "remaster", "remastered", "202 remaster");
        radioEdit = has(value, "radio edit", "single edit");
        extended = has(value, "extended", "extended mix", "12 inch mix");
        edit = radioEdit || has(value, "edit", "alternate edit", "short edit");
        demo = has(value, "demo", "demo version", "rough demo");
    }

    public static RecordingVariant of(Track track) {
        return new RecordingVariant(track == null ? "" : track.title);
    }

    public boolean isCover() { return cover; }
    public boolean isRemix() { return remix; }
    public boolean isAcoustic() { return acoustic; }
    public boolean isKaraoke() { return karaoke; }
    public boolean isEightD() { return eightD; }
    public boolean isLoFi() { return loFi; }
    public boolean isRemaster() { return remaster; }
    public boolean isEdited() { return edit; }
    public boolean isExtended() { return extended; }
    public boolean isDemo() { return demo; }

    /**
     * Conflicting explicit labels are evidence of different cuts. An absent label is
     * unknown, not evidence that a track is the studio/original version.
     */
    public boolean compatibleWith(RecordingVariant other) {
        if (other == null) return true;
        return !(opposite(live, studio, other.live, other.studio)
                || opposite(slowed, spedUp, other.slowed, other.spedUp)
                || opposite(instrumental, vocal, other.instrumental, other.vocal)
                || opposite(radioEdit, extended, other.radioEdit, other.extended));
    }

    private static boolean opposite(boolean leftA, boolean leftB, boolean rightA, boolean rightB) {
        return (leftA && rightB) || (leftB && rightA);
    }

    private static String normalize(String title) {
        if (title == null || title.isEmpty()) return " ";
        return " " + title.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim() + " ";
    }

    private static boolean has(String value, String... markers) {
        for (String marker : markers) {
            String normalized = " " + marker.toLowerCase(Locale.ROOT)
                    .replaceAll("[^\\p{L}\\p{N}]+", " ").trim() + " ";
            if (value.contains(normalized)) return true;
        }
        return false;
    }
}
