package com.basarsy.skyline.route.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class IanaTimeZoneTest {

    private final IanaTimeZone.Validator validator = new IanaTimeZone.Validator();

    @ParameterizedTest
    @ValueSource(strings = {"Europe/Istanbul", "America/New_York", "US/Eastern"})
    void aRegionZoneWithDaylightSavingRulesIsValid(String zone) {
        assertThat(validator.isValid(zone, null)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Etc/GMT-3", "UTC", "GMT0", "EST", "+03:00", "Europe/Istambul", ""})
    void aFixedOffsetOrUnknownIdIsRejected(String zone) {
        assertThat(validator.isValid(zone, null)).isFalse();
    }

    @Test
    void nullIsLeftToNotBlank() {
        assertThat(validator.isValid(null, null)).isTrue();
    }
}
