package com.confia.invoicing.infrastructure;

import com.confia.invoicing.application.ContentHasher;
import com.confia.shared.security.Digests;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Objects;

/** {@link ContentHasher} over {@link Digests#sha256}, the one place of the system that hashes. */
public final class Sha256ContentHasher implements ContentHasher {

    @Override
    public String sha256Hex(String canonicalContent) {
        Objects.requireNonNull(canonicalContent, "canonicalContent");
        return HexFormat.of().formatHex(Digests.sha256(canonicalContent.getBytes(StandardCharsets.UTF_8)));
    }
}
