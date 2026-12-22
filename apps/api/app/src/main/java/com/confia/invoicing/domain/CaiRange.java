package com.confia.invoicing.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * An authorization of the SAR to issue the fiscal documents of one type, at one establishment and emission point, with the
 * numbers {@code rangeFrom} to {@code rangeTo} until {@code issuanceDeadline} (docs/04-cumplimiento-fiscal-sar.md,
 * section 3; INV-26 and INV-27 of docs/02-modelo-de-dominio.md). What the SAR authorized never changes: an operation here
 * returns a new value with only the life cycle moved, and the database refuses to change the rest.
 *
 * <p>Life cycle of this cut: a range is registered {@code PENDING}; somebody other than the registrant activates it;
 * either of the two non-final states can be suspended; there is no reactivation. {@code EXHAUSTED} and the stored {@code
 * EXPIRED} belong to the issuance cut: {@link #allocate} advances {@code currentNumber} and exhausts the range with its last
 * number; an overdue range is only <em>displayed</em> as expired ({@link #displayStatus}) and cannot be activated.
 *
 * <p>PENDING VALIDATION WITH THE ACCOUNTANT (docs/04, sections 2 and 3, risk R02): the alphabet and length of the CAI and of
 * the codes, and the document type names, are provisional. Overlap between ranges and the single active range are rules of
 * the use case and of the database, because they need the other rows.
 *
 * @param currentNumber the last correlative assigned; {@code rangeFrom - 1} until the first one
 * @param activatedBy who activated it, never the registrant
 * @param suspensionReason why it was suspended, stripped, at most {@value #MAX_REASON_LENGTH} characters
 * @param version advances with every change of the life cycle
 */
public record CaiRange(UUID id, String cai, FiscalDocumentType documentType, String establishmentCode,
        String emissionPointCode, long rangeFrom, long rangeTo, long currentNumber, LocalDate authorizedOn,
        LocalDate issuanceDeadline, CaiRangeStatus status, UUID registeredBy, UUID activatedBy, Instant activatedAt,
        UUID suspendedBy, Instant suspendedAt, String suspensionReason, long version, Instant createdAt,
        Instant updatedAt) {

    /** The largest integer a browser reads without losing a digit: the contract carries the bounds as JSON numbers. */
    public static final long MAX_NUMBER = 9_007_199_254_740_991L;
    public static final int MAX_REASON_LENGTH = 500;

    private static final LocalDate EARLIEST = LocalDate.of(2000, 1, 1);
    private static final LocalDate LATEST = LocalDate.of(2100, 12, 31);
    private static final Pattern CAI = Pattern.compile("[A-Za-z0-9-]{1,50}");
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9]{1,10}");
    private static final Pattern CONTROL_OR_FORMAT = Pattern.compile("[\\p{Cc}\\p{Cf}]");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public CaiRange {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(registeredBy, "registeredBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        require(documentType != null);
        require(cai != null && CAI.matcher(cai).matches());
        require(establishmentCode != null && CODE.matcher(establishmentCode).matches());
        require(emissionPointCode != null && CODE.matcher(emissionPointCode).matches());
        require(rangeFrom > 0 && rangeTo >= rangeFrom && rangeTo <= MAX_NUMBER);
        require(currentNumber >= rangeFrom - 1 && currentNumber <= rangeTo);
        require(authorizedOn != null && issuanceDeadline != null && version >= 0);
        require(inWindow(authorizedOn) && inWindow(issuanceDeadline) && issuanceDeadline.isAfter(authorizedOn));
    }

    /**
     * Registers a range: pending, at version zero, with {@code currentNumber} one before the first number.
     *
     * @param documentType the code of a {@link FiscalDocumentType}
     * @throws InvalidCaiRangeValueException when a value breaks a rule
     */
    public static CaiRange register(UUID id, String cai, String documentType, String establishmentCode,
            String emissionPointCode, long rangeFrom, long rangeTo, LocalDate authorizedOn, LocalDate issuanceDeadline,
            UUID registeredBy, Instant now) {
        return new CaiRange(id, cai, FiscalDocumentType.parse(documentType), establishmentCode, emissionPointCode,
                rangeFrom, rangeTo, rangeFrom - 1, authorizedOn, issuanceDeadline, CaiRangeStatus.PENDING, registeredBy,
                null, null, null, null, null, 0, now, now);
    }

    /** A range as the database holds it; the same checks as a new one. */
    public static CaiRange rehydrate(UUID id, String cai, FiscalDocumentType documentType, String establishmentCode,
            String emissionPointCode, long rangeFrom, long rangeTo, long currentNumber, LocalDate authorizedOn,
            LocalDate issuanceDeadline, CaiRangeStatus status, UUID registeredBy, UUID activatedBy, Instant activatedAt,
            UUID suspendedBy, Instant suspendedAt, String suspensionReason, long version, Instant createdAt,
            Instant updatedAt) {
        return new CaiRange(id, cai, documentType, establishmentCode, emissionPointCode, rangeFrom, rangeTo,
                currentNumber, authorizedOn, issuanceDeadline, status, registeredBy, activatedBy, activatedAt,
                suspendedBy, suspendedAt, suspensionReason, version, createdAt, updatedAt);
    }

    /**
     * Activates a pending range. The checks run in this order: the status, the dual control, the deadline.
     *
     * @param actor who activates
     * @param today the day of Honduras, from {@link FiscalCalendar#today}
     * @throws InvalidCaiRangeStateException when the range is not pending
     * @throws CaiRangeSelfActivationException when the actor is the registrant
     * @throws CaiRangeExpiredException when today is after the issuance deadline
     */
    public CaiRange activate(UUID actor, LocalDate today, Instant now) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(today, "today");
        if (status != CaiRangeStatus.PENDING) {
            throw new InvalidCaiRangeStateException();
        }
        if (actor.equals(registeredBy)) {
            throw new CaiRangeSelfActivationException();
        }
        if (today.isAfter(issuanceDeadline)) {
            throw new CaiRangeExpiredException();
        }
        return new CaiRange(id, cai, documentType, establishmentCode, emissionPointCode, rangeFrom, rangeTo,
                currentNumber, authorizedOn, issuanceDeadline, CaiRangeStatus.ACTIVE, registeredBy, actor, now, null,
                null, null, version + 1, createdAt, lastChangeAt(now));
    }

    /**
     * Suspends a pending or an active range; there is no way back in this cut.
     *
     * @throws InvalidCaiRangeStateException when the range is neither pending nor active
     * @throws InvalidCaiRangeValueException when the reason is blank, too long or holds a control character
     */
    public CaiRange suspend(UUID actor, String reason, Instant now) {
        Objects.requireNonNull(actor, "actor");
        if (status != CaiRangeStatus.PENDING && status != CaiRangeStatus.ACTIVE) {
            throw new InvalidCaiRangeStateException();
        }
        require(reason != null);
        String stripped = reason.strip();
        require(!stripped.isEmpty() && stripped.length() <= MAX_REASON_LENGTH
                && !CONTROL_OR_FORMAT.matcher(stripped).find());
        return new CaiRange(id, cai, documentType, establishmentCode, emissionPointCode, rangeFrom, rangeTo,
                currentNumber, authorizedOn, issuanceDeadline, CaiRangeStatus.SUSPENDED, registeredBy, activatedBy,
                activatedAt, actor, now, stripped, version + 1, createdAt, lastChangeAt(now));
    }

    /**
     * Takes the next correlative (INV-26, INV-27). The caller holds the lock of this row and persists the returned range with
     * the document in one transaction, so a failure leaves no gap. The checks run in this order: the status (an exhausted
     * range answers {@link CaiRangeExhaustedException}, any other status that is not active {@link
     * CaiRangeNotActiveException}), the end of the range, and the issuance deadline (the deadline day itself is valid).
     * Taking the last number moves the range to {@code EXHAUSTED}.
     *
     * @param today the day of Honduras, from {@link FiscalCalendar#today}
     * @throws CaiRangeExhaustedException when the range is exhausted or no number is left
     * @throws CaiRangeNotActiveException when the range is pending, suspended or expired
     * @throws CaiRangeDeadlinePassedException when today is after the issuance deadline
     */
    public CaiRangeAllocation allocate(LocalDate today, Instant now) {
        Objects.requireNonNull(today, "today");
        Objects.requireNonNull(now, "now");
        if (status == CaiRangeStatus.EXHAUSTED) {
            throw new CaiRangeExhaustedException();
        }
        if (status != CaiRangeStatus.ACTIVE) {
            throw new CaiRangeNotActiveException();
        }
        if (currentNumber >= rangeTo) {
            throw new CaiRangeExhaustedException();
        }
        if (today.isAfter(issuanceDeadline)) {
            throw new CaiRangeDeadlinePassedException();
        }
        long number = currentNumber + 1;
        CaiRangeStatus next = number == rangeTo ? CaiRangeStatus.EXHAUSTED : CaiRangeStatus.ACTIVE;
        return new CaiRangeAllocation(number, new CaiRange(id, cai, documentType, establishmentCode, emissionPointCode,
                rangeFrom, rangeTo, number, authorizedOn, issuanceDeadline, next, registeredBy, activatedBy, activatedAt,
                suspendedBy, suspendedAt, suspensionReason, version + 1, createdAt, lastChangeAt(now)));
    }

    /**
     * The instant of the last change never goes back (the table refuses it): if the clock stepped back, the change keeps
     * the previous instant instead of being refused. The activation and the suspension keep their own instant.
     */
    private Instant lastChangeAt(Instant now) {
        Objects.requireNonNull(now, "now");
        return now.isAfter(updatedAt) ? now : updatedAt;
    }

    /**
     * The status to show as of a day: a pending or active range whose deadline passed is {@code EXPIRED}, whatever the
     * stored status says; the rest show their own.
     */
    public CaiRangeStatus displayStatus(LocalDate today) {
        return isOpen() && today.isAfter(issuanceDeadline) ? CaiRangeStatus.EXPIRED : status;
    }

    /**
     * How much of the range is used, how many days are left and how urgent that is, as of a day. The levels are exact: they
     * compare {@code consumed * 100} with {@code threshold * total} in whole numbers (both fit in a {@code long} because
     * {@link #MAX_NUMBER} caps the range), so a rounded display percentage never raises a level early. Only a pending or
     * active range that is not overdue raises one: a suspended, exhausted or expired range is already blocked.
     */
    public Consumption consumption(LocalDate today, AlertThresholds thresholds) {
        Objects.requireNonNull(today, "today");
        Objects.requireNonNull(thresholds, "thresholds");
        long total = rangeTo - rangeFrom + 1;
        long consumed = currentNumber - rangeFrom + 1;
        BigDecimal percent = BigDecimal.valueOf(consumed).multiply(HUNDRED)
                .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);
        long days = Math.max(0, ChronoUnit.DAYS.between(today, issuanceDeadline));
        boolean raisesAlerts = displayStatus(today) == status && isOpen();
        AlertLevel byConsumption = AlertLevel.NONE;
        AlertLevel byDeadline = AlertLevel.NONE;
        if (raisesAlerts) {
            long scaled = Math.multiplyExact(consumed, 100L);
            if (scaled >= Math.multiplyExact((long) thresholds.criticalPercent(), total)) {
                byConsumption = AlertLevel.CRITICAL;
            } else if (scaled >= Math.multiplyExact((long) thresholds.warningPercent(), total)) {
                byConsumption = AlertLevel.WARNING;
            } else if (scaled >= Math.multiplyExact((long) thresholds.informativePercent(), total)) {
                byConsumption = AlertLevel.INFORMATIVE;
            }
            if (days <= thresholds.criticalDays()) {
                byDeadline = AlertLevel.CRITICAL;
            } else if (days <= thresholds.warningDays()) {
                byDeadline = AlertLevel.WARNING;
            } else if (days <= thresholds.informativeDays()) {
                byDeadline = AlertLevel.INFORMATIVE;
            }
        }
        return new Consumption(total, consumed, total - consumed, percent, days, byConsumption, byDeadline,
                byConsumption.max(byDeadline));
    }

    private boolean isOpen() {
        return status == CaiRangeStatus.PENDING || status == CaiRangeStatus.ACTIVE;
    }

    private static boolean inWindow(LocalDate day) {
        return !day.isBefore(EARLIEST) && !day.isAfter(LATEST);
    }

    private static void require(boolean condition) {
        if (!condition) {
            throw new InvalidCaiRangeValueException();
        }
    }
}
