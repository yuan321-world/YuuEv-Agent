package com.yuuev.security;

import com.yuuev.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class JwtTokenProviderTest {

    private JwtTokenProvider provider;

    @BeforeEach
    void setUp() {
        AppProperties properties = new AppProperties();
        properties.getJwt().setSecret("unit-test-super-secret-key-at-least-32-bytes-long");
        properties.getJwt().setAccessExpireMinutes(120);
        properties.getJwt().setRefreshExpireDays(7);
        provider = new JwtTokenProvider(properties);
    }

    @Test
    void createsAndParsesAccessTokenWithTypeIsolation() {
        String token = provider.createAccessToken(42L, "alice");

        Optional<JwtTokenProvider.ParsedToken> parsed = provider.parseToken(token, JwtTokenProvider.TYPE_ACCESS);
        assertThat(parsed).isPresent();
        assertThat(parsed.get().userId()).isEqualTo(42L);
        assertThat(parsed.get().username()).isEqualTo("alice");
        assertThat(provider.parseToken(token, JwtTokenProvider.TYPE_REFRESH)).isEmpty();
    }

    @Test
    void createsAndParsesRefreshTokenWithJti() {
        JwtTokenProvider.RefreshTokenBundle bundle = provider.createRefreshToken(7L, "bob");

        assertThat(bundle.jti()).isNotBlank();
        Optional<JwtTokenProvider.ParsedToken> parsed =
                provider.parseToken(bundle.token(), JwtTokenProvider.TYPE_REFRESH);
        assertThat(parsed).isPresent();
        assertThat(parsed.get().userId()).isEqualTo(7L);
        assertThat(parsed.get().jti()).isEqualTo(bundle.jti());
        assertThat(provider.parseToken(bundle.token(), JwtTokenProvider.TYPE_ACCESS)).isEmpty();
    }

    @Test
    void rejectsTamperedToken() {
        String token = provider.createAccessToken(1L, "alice") + "tamper";
        assertThat(provider.parseToken(token, JwtTokenProvider.TYPE_ACCESS)).isEmpty();
    }
}
