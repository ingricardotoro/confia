package com.confia.invoicing.domain;

/**
 * What the database counts about the documents of one CAI range, read in one statement together with the counter of the range.
 *
 * @param issued every document of the range, whatever its status
 * @param inForce the documents that are issued or credited (a credited invoice stays in force: the credit note is another number)
 * @param voided the documents that are voided
 * @param justifiedVoided the voided documents that have a void decision of outcome APPROVED
 * @param insideCounter the documents whose number lies between the first number of the range and its counter
 */
public record DocumentCounts(long issued, long inForce, long voided, long justifiedVoided, long insideCounter) {

    public DocumentCounts {
        if (issued < 0 || inForce < 0 || voided < 0 || justifiedVoided < 0 || insideCounter < 0
                || inForce + voided != issued || justifiedVoided > voided || insideCounter > issued) {
            throw new IllegalArgumentException("the counts of the documents of a range contradict each other");
        }
    }
}
