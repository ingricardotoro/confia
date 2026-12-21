package com.confia.invoicing.application;

import com.confia.invoicing.domain.CaiRangeStatus;
import java.time.LocalDate;

/**
 * The filter of a list. The status is the one the list SHOWS (see {@code CaiRange.displayStatus}): {@code expired} also
 * matches a pending or active range whose deadline is before {@code today}, and {@code pending} and {@code active} match
 * only the ones that are not overdue.
 *
 * @param status the displayed status wanted, or {@code null} for every one
 * @param today the day of Honduras the list is read on
 */
public record CaiRangeFilter(CaiRangeStatus status, LocalDate today) {
}
