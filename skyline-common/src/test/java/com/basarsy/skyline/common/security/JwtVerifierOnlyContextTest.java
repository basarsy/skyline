package com.basarsy.skyline.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** What every service except skyline-auth runs with: the public key alone. */
class JwtVerifierOnlyContextTest {

    @Configuration
    @EnableConfigurationProperties(JwtProperties.class)
    @Import(JwtService.class)
    static class Verifier {}

    @Test
    void aServiceStartsWithOnlyThePublicKeyAndAcceptsSkylineAuthTokens() {
        try (var context = new SpringApplicationBuilder(Verifier.class)
                .web(WebApplicationType.NONE)
                .properties("spring.config.import=classpath:test-only-jwt-public-key.yml")
                .run()) {
            assertThat(context.getEnvironment().getProperty("jwt.private-key")).isNull();
            var user = new SkylineUserDetails(UUID.randomUUID(), "pax@skyline.test", null,
                    List.of(new SimpleGrantedAuthority("ROLE_PASSENGER")));
            assertThat(context.getBean(JwtService.class).isAccessToken(TestJwtTokens.accessToken(user))).isTrue();
        }
    }

    @Test
    void aServiceDoesNotStartWithoutThePublicKey() {
        new ApplicationContextRunner().withUserConfiguration(Verifier.class)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("JWT_PUBLIC_KEY"));
    }
}
