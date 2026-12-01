package com.confia.charges.domain;

import com.confia.kernel.DomainException;

/**
 * The map of posting accounts cannot post a charge of the category of the concept (receivable, revenue or tax payable missing). Published to clients as the Problem Details code {@code posting-accounts-incomplete}.
 */
public final class PostingAccountsIncompleteException extends DomainException {

    public static final String CODE = "posting-accounts-incomplete";

    public PostingAccountsIncompleteException() {
        super(CODE, "the posting account map is incomplete for the charge");
    }
}
