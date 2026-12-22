package com.confia.invoicing.application;

import com.confia.invoicing.domain.IdempotencyKeyRequiredException;
import com.confia.invoicing.domain.InvalidFiscalDocumentException;
import com.confia.shared.security.Digests;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * What the issuance does with the request before the transaction: reads the Idempotency-Key (1 to 128 visible characters), makes
 * the identifier of the request for the audit entry and digests what the request asked, including who asked, so that another staff
 * member with the same key and body gets no result.
 */
final class InvoiceRequests {

    private static final Pattern KEY = Pattern.compile("[!-~]{1,128}");

    private InvoiceRequests() {
    }

    static String key(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IdempotencyKeyRequiredException();
        }
        if (!KEY.matcher(idempotencyKey).matches()) {
            throw new InvalidFiscalDocumentException();
        }
        return idempotencyKey;
    }

    /** SHA-256 of the parts, in order and separated, in lowercase hexadecimal. */
    static String hash(String operation, Object... parts) {
        StringBuilder text = new StringBuilder("v1|").append(operation);
        for (Object part : parts) {
            text.append('|').append(part);
        }
        return HexFormat.of().formatHex(Digests.sha256(text.toString().getBytes(StandardCharsets.UTF_8)));
    }

    static UUID requestId(String requestId) {
        return InvoicingAudit.requestId(requestId);
    }
}
