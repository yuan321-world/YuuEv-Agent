package com.yuuev.security;

import com.yuuev.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AesGcmCryptoServiceTest {

    private AesGcmCryptoService cryptoService;

    @BeforeEach
    void setUp() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        AppProperties properties = new AppProperties();
        properties.getCrypto().setAesGcmKeyBase64(Base64.getEncoder().encodeToString(key));
        cryptoService = new AesGcmCryptoService(properties);
    }

    @Test
    void encryptAndDecryptRoundTripWithUniqueIv() {
        String apiKey = "sk-test-1234567890abcdef";
        String cipher1 = cryptoService.encrypt(apiKey);
        String cipher2 = cryptoService.encrypt(apiKey);

        assertThat(cipher1).isNotEqualTo(cipher2);
        assertThat(cipher1).doesNotContain(apiKey);
        assertThat(cryptoService.decrypt(cipher1)).isEqualTo(apiKey);
        assertThat(cryptoService.decrypt(cipher2)).isEqualTo(apiKey);
    }

    @Test
    void tamperedCiphertextFailsAuthentication() {
        String cipher = cryptoService.encrypt("sk-secret-key-xyz");
        byte[] raw = Base64.getDecoder().decode(cipher);
        raw[raw.length - 1] ^= 0x01;
        String tampered = Base64.getEncoder().encodeToString(raw);

        assertThatThrownBy(() -> cryptoService.decrypt(tampered))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void maskApiKeyHidesMiddleSection() {
        assertThat(cryptoService.maskApiKey("sk-1234567890abcd")).isEqualTo("sk-1****abcd");
        assertThat(cryptoService.maskApiKey("short")).isEqualTo("****");
        assertThat(cryptoService.maskApiKey("   ")).isEmpty();
    }
}
