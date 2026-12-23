package com.confia.invoicing.infrastructure;

import com.confia.invoicing.application.ReceiverRtnProtector;
import com.confia.invoicing.application.ReceiverRtnReader;
import com.confia.kernel.AeadIntegrityException;
import com.confia.kernel.InstitutionId;
import com.confia.shared.crypto.ColumnEncryptionService;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * The adapter of {@link ReceiverRtnProtector} over the shared column encryption: the RTN is encrypted with the data-encryption key of
 * the institution, bound to {@code invoicing_fiscal_document}, the column {@code receiver_rtn_encrypted} and the row of the document
 * (so a value copied to another row or column fails to decrypt). It must run inside the transaction of the use case. Nothing here is
 * ever logged.
 */
public final class ColumnEncryptionReceiverRtnProtector implements ReceiverRtnProtector, ReceiverRtnReader {

    static final String TABLE = "invoicing_fiscal_document";
    static final String RTN_COLUMN = "receiver_rtn_encrypted";

    private final ColumnEncryptionService encryption;

    public ColumnEncryptionReceiverRtnProtector(ColumnEncryptionService encryption) {
        this.encryption = encryption;
    }

    @Override
    public String reveal(InstitutionId institutionId, UUID documentId, String protectedRtn) {
        try {
            return new String(encryption.decrypt(TABLE, RTN_COLUMN, institutionId, institutionId.value() + ":" + documentId,
                    protectedRtn), StandardCharsets.UTF_8);
        } catch (AeadIntegrityException e) {
            // A value that does not authenticate against its row is a broken record, never a client error, and says nothing of the RTN.
            throw new IllegalStateException("the stored RTN of a document does not authenticate", e);
        }
    }

    @Override
    public String protect(InstitutionId institutionId, UUID documentId, String rtn) {
        return encryption.encryptForNewValue(TABLE, RTN_COLUMN, institutionId, institutionId.value() + ":" + documentId,
                rtn.getBytes(StandardCharsets.UTF_8));
    }
}
