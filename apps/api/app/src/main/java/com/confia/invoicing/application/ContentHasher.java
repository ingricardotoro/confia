package com.confia.invoicing.application;

/**
 * The hash of the canonical content of a fiscal document (INV-25). The domain produces the deterministic text and knows no
 * hashing; the implementation lives in {@code infrastructure} and delegates to the one place that hashes
 * ({@code shared.security.Digests}).
 */
public interface ContentHasher {

    /** SHA-256 of the UTF-8 bytes of {@code canonicalContent}, as 64 lowercase hexadecimal characters. */
    String sha256Hex(String canonicalContent);
}
