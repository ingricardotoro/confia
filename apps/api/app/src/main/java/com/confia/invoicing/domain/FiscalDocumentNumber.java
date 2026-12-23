package com.confia.invoicing.domain;

import java.util.regex.Pattern;

/**
 * The number of a fiscal document in its four segments, copied from the range that authorized it: the establishment, the
 * emission point, the type and the correlative (docs/04-cumplimiento-fiscal-sar.md, section 2). Displayed as
 * {@code EEE-PPP-TT-CCCCCCCC}.
 *
 * <p>PENDING VALIDATION WITH THE ACCOUNTANT (docs/04, section 2, risk R02): the type code {@value #INVOICE_TYPE_CODE} of the
 * invoice (the one of the document's illustrative example) and {@value #CREDIT_NOTE_TYPE_CODE} of the credit note (an
 * assumption: docs/04 gives no code for it), the separator, and the lengths of the segments: here the codes
 * are padded on the left with zeros to three characters and the correlative to eight digits, and a longer value is never
 * truncated.
 *
 * @param typeCode two digits
 */
public record FiscalDocumentNumber(String establishmentCode, String emissionPointCode, String typeCode,
        long sequenceNumber) {

    /** PROVISIONAL: the code of the invoice in the number. */
    public static final String INVOICE_TYPE_CODE = "01";

    /** PROVISIONAL, PENDING VALIDATION WITH THE ACCOUNTANT (risk R02): the code of the credit note in the number. */
    public static final String CREDIT_NOTE_TYPE_CODE = "03";

    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9]{1,10}");
    private static final Pattern TYPE = Pattern.compile("[0-9]{2}");
    private static final int CODE_WIDTH = 3;
    private static final int SEQUENCE_WIDTH = 8;

    public FiscalDocumentNumber {
        if (establishmentCode == null || !CODE.matcher(establishmentCode).matches()
                || emissionPointCode == null || !CODE.matcher(emissionPointCode).matches()
                || typeCode == null || !TYPE.matcher(typeCode).matches()
                || sequenceNumber < 1 || sequenceNumber > CaiRange.MAX_NUMBER) {
            throw new InvalidFiscalDocumentException();
        }
    }

    /**
     * @throws InvalidFiscalDocumentException when the type is missing or is neither the invoice nor the credit note (the only
     *         types with a code in this cut), or a segment is malformed
     */
    public static FiscalDocumentNumber of(FiscalDocumentType type, String establishmentCode, String emissionPointCode,
            long sequenceNumber) {
        if (type == FiscalDocumentType.INVOICE) {
            return new FiscalDocumentNumber(establishmentCode, emissionPointCode, INVOICE_TYPE_CODE, sequenceNumber);
        }
        if (type == FiscalDocumentType.CREDIT_NOTE) {
            return new FiscalDocumentNumber(establishmentCode, emissionPointCode, CREDIT_NOTE_TYPE_CODE, sequenceNumber);
        }
        throw new InvalidFiscalDocumentException();
    }

    /** {@code EEE-PPP-TT-CCCCCCCC}. */
    public String format() {
        return pad(establishmentCode, CODE_WIDTH) + "-" + pad(emissionPointCode, CODE_WIDTH) + "-" + typeCode + "-"
                + pad(Long.toString(sequenceNumber), SEQUENCE_WIDTH);
    }

    private static String pad(String value, int width) {
        return "0".repeat(Math.max(0, width - value.length())) + value;
    }
}
