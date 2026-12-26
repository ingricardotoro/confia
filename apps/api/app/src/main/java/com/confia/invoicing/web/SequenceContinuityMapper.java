package com.confia.invoicing.web;

import com.confia.invoicing.application.Page;
import com.confia.invoicing.application.RangeContinuityView;
import com.confia.invoicing.application.SequenceContinuityDetail;
import com.confia.invoicing.application.VoidedNumber;

/** Turns the continuity of the use cases into the DTOs of the API; nothing here computes a figure. */
final class SequenceContinuityMapper {

    private SequenceContinuityMapper() {
    }

    static RangeContinuityPageResponse toResponse(Page<RangeContinuityView> page) {
        return new RangeContinuityPageResponse(page.items().stream().map(SequenceContinuityMapper::toResponse).toList(),
                page.total(), page.page(), page.size());
    }

    static RangeContinuityResponse toResponse(RangeContinuityView c) {
        return new RangeContinuityResponse(c.id(), c.cai(), c.documentType(), c.establishmentCode(), c.emissionPointCode(),
                c.rangeFrom(), c.rangeTo(), c.currentNumber(), c.authorizedOn(), c.issuanceDeadline(), c.status(),
                c.authorizedNumbers(), c.issued(), c.inForce(), c.voided(), c.justifiedVoided(), c.voidedWithoutDecision(),
                c.missingNumbers(), c.unjustifiedGaps(), c.documentsBeyondCounter(), c.hasIntegrityDefect(), c.unusedNumbers(),
                c.availableNumbers());
    }

    static SequenceContinuityDetailResponse toResponse(SequenceContinuityDetail detail) {
        Page<VoidedNumber> voided = detail.voidedNumbers();
        return new SequenceContinuityDetailResponse(toResponse(detail.range()),
                detail.gapIntervals().stream().map(gap -> new NumberIntervalResponse(gap.from(), gap.to(), gap.count())).toList(),
                detail.gapIntervalsTruncated(),
                new VoidedNumberPageResponse(voided.items().stream().map(SequenceContinuityMapper::toResponse).toList(),
                        voided.total(), voided.page(), voided.size()));
    }

    private static VoidedNumberResponse toResponse(VoidedNumber number) {
        VoidedNumber.Decision decision = number.decision();
        return new VoidedNumberResponse(number.documentId(), number.sequenceNumber(), number.documentNumber(), number.issuedAt(),
                number.justified(), decision == null ? null
                        : new VoidedNumberResponse.ApprovedDecision(decision.decidedAt(), decision.decidedBy(), decision.reasonCode()));
    }
}
