package com.basarsy.skyline.reservation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/**
 * Names are printed in the emails Skyline sends about a booking, so they are held to what a name looks like in
 * any script (letters and combining marks, spaces, hyphens, apostrophes, periods; starting with a letter): no
 * digits, links or markup. Sizes are those of the passenger columns.
 */
public record PassengerRequest(
        @NotBlank(message = "First name is required")
        @Size(max = 128)
        @Pattern(regexp = NAME, message = NAME_MESSAGE)
        String firstName,

        @NotBlank(message = "Last name is required")
        @Size(max = 128)
        @Pattern(regexp = NAME, message = NAME_MESSAGE)
        String lastName,

        @NotBlank(message = "Passport number is required")
        @Size(max = 64)
        String passportNumber,

        @NotNull(message = "Date of birth is required")
        @Past(message = "Date of birth must be in the past")
        LocalDate dateOfBirth,

        @NotBlank(message = "Nationality is required")
        @Size(max = 64)
        String nationality
) {
    // A period must end the name or be followed by a space ("J. R.", "St. John", "Jr."), so a name can't carry a
    // bare domain such as "evil.com", which mail clients turn into a link.
    static final String NAME = "\\p{L}(?:[\\p{L}\\p{M} '’-]|\\.(?= |$))*";
    static final String NAME_MESSAGE = "must start with a letter and contain only letters, spaces, hyphens, "
            + "apostrophes and periods (each followed by a space or ending the name)";
}
