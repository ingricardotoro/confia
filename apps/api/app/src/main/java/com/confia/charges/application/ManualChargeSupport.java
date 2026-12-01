package com.confia.charges.application;

import com.confia.catalog.application.directory.PricingDirectory;
import com.confia.charges.domain.AccrualFailure;
import com.confia.charges.domain.ChargeTax;
import com.confia.charges.domain.IdempotencyKeyRequiredException;
import com.confia.charges.domain.InvalidChargesValueException;
import com.confia.charges.domain.ManualChargeTaxUnavailableException;
import com.confia.charges.domain.PostingAccountMap;
import com.confia.charges.domain.PostingAccountsIncompleteException;
import com.confia.charges.domain.TaxRateInfo;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.shared.security.Digests;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/**
 * What the three use cases of the manual charges share: the request key, the hash of what a request asked, the tax of a concept at the
 * first day of a month and the check of the posting accounts. It does no arithmetic: the tax is {@link ChargeTax#taxable}, the same
 * rule the accrual engine applies, with the same reads.
 */
final class ManualChargeSupport {

    private static final Pattern KEY = Pattern.compile("[!-~]{1,128}");

    private ManualChargeSupport() {
    }

    /**
     * The {@code Idempotency-Key} of the request.
     *
     * @throws IdempotencyKeyRequiredException when it is missing
     * @throws InvalidChargesValueException when it is not 1 to 128 visible characters
     */
    static String key(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IdempotencyKeyRequiredException();
        }
        if (!KEY.matcher(idempotencyKey).matches()) {
            throw new InvalidChargesValueException();
        }
        return idempotencyKey;
    }

    /** SHA-256 of the parts, joined by a bar, as 64 lowercase hexadecimal characters: what a key vouches for. */
    static String hashOf(String... parts) {
        return sha256Hex(String.join("|", parts));
    }

    static String sha256Hex(String text) {
        return HexFormat.of().formatHex(Digests.sha256(text.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * The tax of the concept on the base at the first day of the month: none when the concept is not taxable, else the rate in force
     * that day, rounded once HALF_UP to the minor unit.
     *
     * @param lockShare whether the concept's tax rows are locked {@code FOR SHARE} until the end of the transaction
     * @throws ManualChargeTaxUnavailableException when the concept is taxable and its rate is missing, inactive or not in force
     */
    static ChargeTax taxOf(PricingDirectory pricing, InstitutionId institution, PricingDirectory.ConceptTerms terms,
            LocalDate periodStart, Money base, boolean lockShare) {
        if (!terms.taxable()) {
            return ChargeTax.none(base.currency());
        }
        TaxRateInfo rate = null;
        if (terms.taxRateId() != null) {
            rate = pricing.taxRate(institution, terms.taxRateId(), lockShare).map(AccrualEngine::toInfo).orElse(null);
        }
        try {
            return ChargeTax.taxable(rate, periodStart, base);
        } catch (AccrualFailure failure) {
            throw new ManualChargeTaxUnavailableException();
        }
    }

    /**
     * The map of posting accounts, complete for the category and for the tax when there is one.
     *
     * @throws PostingAccountsIncompleteException when the map cannot post the charge
     */
    static PostingAccountMap completeMap(PostingAccountRepository postingAccounts, InstitutionId institution,
            String category, boolean taxed) {
        PostingAccountMap map = new PostingAccountMap(postingAccounts.list(institution));
        if (!map.completeFor(List.of(category), taxed)) {
            throw new PostingAccountsIncompleteException();
        }
        return map;
    }
}
