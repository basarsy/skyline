package com.basarsy.skyline.reservation.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** The retries of failed seat releases run on a timer, whether or not the outbox (which also schedules) is on. */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(SeatReleaseProperties.class)
public class SeatReleaseConfig {
}
