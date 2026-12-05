// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.drishya;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

import io.github.aysrot.core.Track;

/** Turns what a source reported into display text. Missing values give nothing, never a guess. */
final class Meta {
    private Meta() {}

    /** "1.2M views", "1 view", or "" when the count is unknown. */
    static String views(long n) {
        if (n < 0) return "";
        if (n == 1) return "1 view";
        if (n < 1_000) return n + " views";
        if (n < 1_000_000) return compact(n / 1_000.0, "K") + " views";
        if (n < 1_000_000_000) return compact(n / 1_000_000.0, "M") + " views";
        return compact(n / 1_000_000_000.0, "B") + " views";
    }

    private static String compact(double v, String unit) {
        // Truncate, not round, so 999,999 never reads as "1000K".
        double t = Math.floor(v * 10) / 10;
        return t >= 100 || t == Math.floor(t) ? String.format(Locale.ROOT, "%d%s", (long) t, unit)
                : String.format(Locale.ROOT, "%.1f%s", t, unit);
    }

    /** "29 Feb 2024" for an exact date; the source's own wording otherwise; "" when unknown. */
    static String date(String uploadDate) {
        if (uploadDate == null || uploadDate.isEmpty()) return "";
        try {
            return LocalDate.parse(uploadDate).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()));
        } catch (DateTimeParseException e) {
            return uploadDate;
        }
    }

    /** Joins the parts that exist with " · ". */
    static String join(String... parts) {
        StringBuilder out = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isEmpty()) continue;
            if (out.length() > 0) out.append(" · ");
            out.append(p);
        }
        return out.toString();
    }

    /** Views and upload date for a video, whichever are known. */
    static String stats(Track t) {
        return join(views(t.viewCount), date(t.uploadDate));
    }
}
