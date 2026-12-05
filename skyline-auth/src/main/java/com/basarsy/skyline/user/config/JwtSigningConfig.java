package com.basarsy.skyline.user.config;

import com.basarsy.skyline.common.security.JwtProperties;
import com.basarsy.skyline.user.security.JwtSigner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Token signing, which lives in skyline-auth alone: the other services only verify (JwtService). */
@Configuration
@EnableConfigurationProperties(JwtSigningProperties.class)
public class JwtSigningConfig {

    @Bean
    JwtSigner jwtSigner(JwtProperties jwtProperties, JwtSigningProperties signingProperties) {
        return new JwtSigner(jwtProperties, signingProperties);
    }
}
