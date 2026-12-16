package com.quickbite.auth.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TokenHasherTest {

    @Test
    void generatedTokensAreUniqueAndUrlSafe() {
        String first = TokenHasher.generateOpaqueToken();
        String second = TokenHasher.generateOpaqueToken();

        assertThat(first).isNotEqualTo(second);
        assertThat(first).matches("^[A-Za-z0-9_-]{43}$");
    }

    @Test
    void hashIsDeterministic64CharHex() {
        String hash = TokenHasher.sha256Hex("some-token");

        assertThat(hash).isEqualTo(TokenHasher.sha256Hex("some-token"));
        assertThat(hash).matches("^[0-9a-f]{64}$");
        assertThat(hash).isNotEqualTo(TokenHasher.sha256Hex("some-token-2"));
    }

    @Test
    void knownSha256Vector() {
        // SHA-256 of "abc" (FIPS 180-2 test vector)
        assertThat(TokenHasher.sha256Hex("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
