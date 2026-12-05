package com.basarsy.skyline.reservation.controller;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.basarsy.skyline.common.config.SecurityConfig;
import com.basarsy.skyline.common.exception.GlobalExceptionHandler;
import com.basarsy.skyline.common.security.InternalServiceAuthenticationFilter;
import com.basarsy.skyline.common.security.JwtAccessDeniedHandler;
import com.basarsy.skyline.common.security.JwtAuthenticationEntryPoint;
import com.basarsy.skyline.common.security.JwtAuthenticationFilter;
import com.basarsy.skyline.common.security.JwtService;
import com.basarsy.skyline.common.security.SkylineUserDetails;
import com.basarsy.skyline.common.security.TestJwtTokens;
import com.basarsy.skyline.reservation.dto.ReservationResponse;
import com.basarsy.skyline.reservation.service.ReservationCheckInService;
import com.basarsy.skyline.reservation.service.ReservationService;
import java.util.List;
import java.util.UUID;
import org.hamcrest.Matcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Passenger names end up in emails Skyline sends, so they are limited to what a name looks like (no digits, no
 * links) and to the sizes of their columns; a bad one is a 400 with the usual field errors, before any booking.
 */
@WebMvcTest(ReservationController.class)
@ActiveProfiles("test")
@Import({SecurityConfig.class, GlobalExceptionHandler.class, JwtService.class, JwtAuthenticationFilter.class,
        InternalServiceAuthenticationFilter.class, JwtAuthenticationEntryPoint.class, JwtAccessDeniedHandler.class})
class ReservationControllerValidationTest {

    private static final String FLIGHT_ID = UUID.randomUUID().toString();

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ReservationService reservationService;

    @MockitoBean
    private ReservationCheckInService checkInService;

    @BeforeEach
    void setUp() {
        when(reservationService.bookFlight(any())).thenReturn(new ReservationResponse());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Ada", "Zoë", "José", "Mary-Jane", "O'Brien", "D’Arcy", "St. John", "Nguyễn Văn",
            "Björk Guðmundsdóttir", "Αλέξανδρος", "Мария", "J. R.", "Jr.", "Martin Luther King Jr."})
    void aRealNameIsAccepted(String name) throws Exception {
        book(passenger(name, name, "P123", "TR")).andExpect(status().isCreated());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Ada2", "R2D2", "http://evil.example", "evil.example/win", "Click: here", "-Ada", " Ada",
            "'Ada", ".Ada", "<b>Ada</b>", "Ada!", "Win a prize at evil.com", "evil.com", "St.John", "Ada.."})
    void aFirstNameThatIsNotANameIsRejected(String name) throws Exception {
        book(passenger(name, "Lovelace", "P123", "TR"))
                .andExpect(status().isBadRequest())
                .andExpect(fieldError("passenger.firstName"));
        verifyNoInteractions(reservationService);
    }

    @Test
    void aLastNameWithALinkIsRejected() throws Exception {
        book(passenger("Ada", "Visit https://evil.example", "P123", "TR"))
                .andExpect(status().isBadRequest())
                .andExpect(fieldError("passenger.lastName"));
        verifyNoInteractions(reservationService);
    }

    @Test
    void fieldsLongerThanTheirColumnsAreRejected() throws Exception {
        book(passenger("A".repeat(129), "L".repeat(129), "P".repeat(65), "T".repeat(65)))
                .andExpect(status().isBadRequest())
                .andExpect(fieldError("passenger.firstName"))
                .andExpect(fieldError("passenger.lastName"))
                .andExpect(fieldError("passenger.passportNumber"))
                .andExpect(fieldError("passenger.nationality"));
        verifyNoInteractions(reservationService);
    }

    @Test
    void fieldsAsLongAsTheirColumnsAreAccepted() throws Exception {
        book(passenger("A".repeat(128), "L".repeat(128), "P".repeat(64), "T".repeat(64)))
                .andExpect(status().isCreated());
    }

    @Test
    void aGroupPassengerWithDigitsInTheNameIsRejected() throws Exception {
        mvc.perform(post("/api/v1/reservations/group").header(HttpHeaders.AUTHORIZATION, passengerBearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"passengers":[%s,%s],"legs":[{"flightId":"%s","cabinClass":"ECONOMY"}]}"""
                                .formatted(passenger("Ada", "Lovelace", "P123", "TR"),
                                        passenger("Bo", "Lovelace 4 cheap pills", "P456", "TR"), FLIGHT_ID)))
                .andExpect(status().isBadRequest())
                .andExpect(fieldError("passengers[1].lastName"));
        verifyNoInteractions(reservationService);
    }

    private ResultActions book(String passenger) throws Exception {
        return mvc.perform(post("/api/v1/reservations").header(HttpHeaders.AUTHORIZATION, passengerBearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"flightId":"%s","cabinClass":"ECONOMY","passenger":%s}""".formatted(FLIGHT_ID, passenger)));
    }

    private static org.springframework.test.web.servlet.ResultMatcher fieldError(String field) {
        Matcher<Iterable<? super String>> matcher = hasItem(startsWith(field + ": "));
        return jsonPath("$.errors", matcher);
    }

    private static String passenger(String firstName, String lastName, String passport, String nationality) {
        return """
                {"firstName":"%s","lastName":"%s","passportNumber":"%s","dateOfBirth":"1990-01-01",\
                "nationality":"%s"}""".formatted(firstName, lastName, passport, nationality);
    }

    private String passengerBearer() {
        var user = new SkylineUserDetails(UUID.randomUUID(), "pax@skyline.test", null,
                List.of(new SimpleGrantedAuthority("ROLE_PASSENGER")));
        return "Bearer " + TestJwtTokens.accessToken(user);
    }
}
