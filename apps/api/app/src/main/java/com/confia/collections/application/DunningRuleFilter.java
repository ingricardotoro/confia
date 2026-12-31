package com.confia.collections.application;

import com.confia.collections.domain.DunningRuleStatus;

/**
 * The filter of a list.
 *
 * @param status the status wanted, or {@code null} for every one
 */
public record DunningRuleFilter(DunningRuleStatus status) {
}
