package com.basarsy.skyline.common.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void accessDeniedForAnAnonymousCallerIsA401() {
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
                "key", "anonymousUser", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));

        var response = handler.handleAccessDenied(new AccessDeniedException("denied"));

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(response.getBody().message()).isEqualTo("Authentication required");
    }

    @Test
    void accessDeniedWithoutAnyAuthenticationIsA401() {
        assertThat(handler.handleAccessDenied(new AccessDeniedException("denied")).getStatusCode().value()).isEqualTo(401);
    }

    @Test
    void accessDeniedForALoggedInCallerIsA403() {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "pax@skyline.test", null, List.of(new SimpleGrantedAuthority("ROLE_PASSENGER"))));

        var response = handler.handleAccessDenied(new AccessDeniedException("denied"));

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(response.getBody().message()).isEqualTo("Access denied");
    }

    @Test
    void aDataIntegrityViolationLogsTheConstraintNameButNeverTheKeyValues() {
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(GlobalExceptionHandler.class);
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            var postgres = new RuntimeException("ERROR: duplicate key value violates unique constraint \"users_email_key\"\n"
                    + "  Detail: Key (email)=(ada@skyline.test) already exists.");

            var response = handler.handleDataIntegrity(
                    new org.springframework.dao.DataIntegrityViolationException("could not execute statement", postgres));

            assertThat(response.getStatusCode().value()).isEqualTo(409);
            assertThat(appender.list).hasSize(1);
            String logged = appender.list.get(0).getFormattedMessage();
            assertThat(logged).contains("users_email_key").doesNotContain("ada@skyline.test").doesNotContain("Detail");
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void anUnreachableDownstreamServiceIsA503NotA500() {
        feign.Request request = feign.Request.create(feign.Request.HttpMethod.GET, "http://fleet/api/v1/aircraft/1",
                java.util.Map.of(), null, java.nio.charset.StandardCharsets.UTF_8, null);
        var unreachable = new feign.RetryableException(-1, "Connection refused", feign.Request.HttpMethod.GET,
                new java.net.ConnectException("Connection refused"), (Long) null, request);

        var response = handler.handleDownstreamUnavailable(unreachable);

        assertThat(response.getStatusCode().value()).isEqualTo(503);
    }
}
