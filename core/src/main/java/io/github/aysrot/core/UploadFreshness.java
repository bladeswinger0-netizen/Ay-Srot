// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.core;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/**
 * Conservative freshness bonus for Smart Mix.
 * Only exact, valid YYYY-MM-DD dates are considered.
 * Popularity and relative date wording are deliberately ignored.
 */
public final class UploadFreshness {
    public static final double MAX_BONUS = 0.25;

    private UploadFreshness() {}

    public static double bonus(String uploadDate) {
        return bonus(uploadDate, LocalDate.now(ZoneOffset.UTC));
    }

    /** Reference-date overload keeps ranking tests deterministic. */
    public static double bonus(String uploadDate, LocalDate referenceDate) {
        if (uploadDate == null || referenceDate == null
                || !uploadDate.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            return 0.0;
        }

        final LocalDate uploaded;
        try {
            uploaded = LocalDate.parse(uploadDate, DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException invalidDate) {
            return 0.0;
        }

        long ageDays = ChronoUnit.DAYS.between(uploaded, referenceDate);
        if (ageDays < 0) return 0.0;
        if (ageDays <= 30) return MAX_BONUS;
        if (ageDays <= 90) return 0.18;
        if (ageDays <= 180) return 0.12;
        if (ageDays <= 365) return 0.06;
        return 0.0;
    }
}
