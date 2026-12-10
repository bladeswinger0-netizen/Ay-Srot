// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.util.Locale;

/** Conservative title-based recording-variant checks for Smart Mix. */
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
    }

    public static RecordingVariant of(Track track) {
        return new RecordingVariant(track == null ? "" : track.title);
    }

    /**
     * Returns false only for explicit, mutually exclusive version labels.
     * Missing labels are unknown, not evidence that two recordings differ.
     */
    public boolean isCover() { return cover; }
    public boolean isRemix() { return remix; }
    public boolean isAcoustic() { return acoustic; }
    public boolean isKaraoke() { return karaoke; }
    public boolean isEightD() { return eightD; }
    public boolean isLoFi() { return loFi; }

    public boolean compatibleWith(RecordingVariant other) {
        if (other == null) return true;
        return !(opposite(live, studio, other.live, other.studio)
                || opposite(slowed, spedUp, other.slowed, other.spedUp)
                || opposite(instrumental, vocal, other.instrumental, other.vocal));
    }

    private static boolean opposite(boolean leftA, boolean leftB,
                                    boolean rightA, boolean rightB) {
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
