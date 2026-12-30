package com.cloudforge.platform.aws;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SecretCryptoServiceTest {

    private final SecretCryptoService crypto = new SecretCryptoService("test-encryption-key-32-bytes");

    @Test
    void encryptAndDecrypt_roundTripsSecretAndMasksPlaintext() {
        String plain = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY";
        String encrypted = crypto.encrypt(plain);

        assertThat(encrypted).startsWith("enc:v1:");
        assertThat(encrypted).doesNotContain(plain);
        assertThat(crypto.decrypt(encrypted)).isEqualTo(plain);
    }

    @Test
    void decrypt_returnsLegacyPlaintextUnchanged() {
        assertThat(crypto.decrypt("legacy-plain-secret")).isEqualTo("legacy-plain-secret");
    }
}
