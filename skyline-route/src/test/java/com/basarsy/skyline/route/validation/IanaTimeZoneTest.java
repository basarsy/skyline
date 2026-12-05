package com.basarsy.skyline.route.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZoneId;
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
    @ValueSource(strings = {"Etc/GMT-3", "Etc/GMT+5", "UTC", "GMT0"})
    void aFixedOffsetIdTheJvmKnowsIsRejected(String zone) {
        // The id exists in this JDK's tzdata and is a fixed offset, so it is refused for having no rules, not for
        // being unknown.
        assertThat(ZoneId.getAvailableZoneIds()).contains(zone);
        assertThat(ZoneId.of(zone).getRules().isFixedOffset()).isTrue();
        assertThat(validator.isValid(zone, null)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"+03:00", "Europe/Istambul", ""})
    void anOffsetOrUnknownIdIsRejected(String zone) {
        assertThat(validator.isValid(zone, null)).isFalse();
    }

    @Test
    void nullIsLeftToNotBlank() {
        assertThat(validator.isValid(null, null)).isTrue();
    }
}
