/**
 * The {@code collections} capability: collections and late fees (docs/02-modelo-de-dominio.md, section 3.7). Its first cut is the
 * late-fee rule (docs/cortes/collections-dunning-rules.md): the registration of the rule of the institution ({@code
 * DunningRule}) by a person with {@code collections:configure}, its activation by another person with {@code collections:approve}
 * (dual control, docs/03-seguridad.md, section 5.3), the closing of the rule it replaces the day before, and the simulation of the
 * late fee of a student, line by line, at a cutoff date. The use cases are {@code ManageDunningRules} and {@code SimulateLateFees},
 * under {@code /api/v1/collections}. No late fee is applied to the ledger and no tax is computed on it (S7): the simulation only
 * shows what the rule would charge. The terms of a rule never change and a rule is never deleted: the database refuses both.
 *
 * <p>It reads the open charges of a student through the public API of {@code payments} and the scholarships a student holds
 * through the public API of {@code scholarships}; it imports the domain of neither.
 */
package com.confia.collections;
