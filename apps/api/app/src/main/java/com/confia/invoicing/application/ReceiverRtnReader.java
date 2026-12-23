package com.confia.invoicing.application;

import com.confia.kernel.InstitutionId;
import java.util.UUID;

/**
 * Output port that turns the stored, encrypted RTN of the receiver of a document back into the plain RTN, so that a credit note repeats
 * the receiver of its invoice (docs/cortes/invoicing-credit-notes.md). It must run inside the transaction of the use case. The plain RTN
 * lives only in memory, goes into the canonical content that is hashed and is encrypted again for the note: it is never logged nor
 * audited.
 */
public interface ReceiverRtnReader {

    /** The plain RTN of the document {@code documentId} whose stored value is {@code protectedRtn}. */
    String reveal(InstitutionId institutionId, UUID documentId, String protectedRtn);
}
