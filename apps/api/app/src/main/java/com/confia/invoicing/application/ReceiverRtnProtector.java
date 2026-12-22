package com.confia.invoicing.application;

import com.confia.kernel.InstitutionId;
import java.util.UUID;

/**
 * Output port that turns the RTN of the receiver of a document into what is stored: the value encrypted by column and bound to the
 * row it belongs to. It must run inside the transaction of the use case, because the first encryption of an institution may create its
 * data-encryption key. The RTN is never logged nor audited.
 */
public interface ReceiverRtnProtector {

    /** The encrypted column value of the RTN of the document {@code documentId}. */
    String protect(InstitutionId institutionId, UUID documentId, String rtn);
}
