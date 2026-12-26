package com.confia.invoicing.application;

import com.confia.invoicing.domain.CaiRangeStatus;
import com.confia.invoicing.domain.FiscalDocumentType;
import java.time.LocalDate;

/**
 * The filter of the continuity list. The status is the one the list SHOWS, as in {@link CaiRangeFilter}: {@code expired} also matches
 * a pending or active range whose deadline is before {@code today}.
 *
 * @param status the displayed status wanted, or {@code null} for every one
 * @param documentType the type of document wanted, or {@code null} for every one
 * @param today the day of Honduras the report is read on
 */
public record ContinuityFilter(CaiRangeStatus status, FiscalDocumentType documentType, LocalDate today) {
}
