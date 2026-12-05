package com.basarsy.skyline.crew.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.basarsy.skyline.common.exception.ResourceNotFoundException;
import com.basarsy.skyline.common.exception.SkylineException;
import com.basarsy.skyline.crew.client.ScheduleClient;
import com.basarsy.skyline.crew.client.dto.FlightResponse;
import com.basarsy.skyline.crew.client.dto.FlightStatus;
import com.basarsy.skyline.crew.dto.CrewMemberRequest;
import com.basarsy.skyline.crew.dto.CrewMemberResponse;
import com.basarsy.skyline.crew.dto.FlightCrewAssignmentRequest;
import com.basarsy.skyline.crew.entity.CrewMember;
import com.basarsy.skyline.crew.entity.CrewRole;
import com.basarsy.skyline.crew.entity.FlightCrew;
import com.basarsy.skyline.crew.mapper.CrewMapperImpl;
import com.basarsy.skyline.crew.repository.CrewLock;
import com.basarsy.skyline.crew.repository.CrewMemberRepository;
import com.basarsy.skyline.crew.repository.FlightCrewRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;

class CrewServiceImplTest {

    private final CrewMemberRepository members = mock(CrewMemberRepository.class);
    private final FlightCrewRepository assignments = mock(FlightCrewRepository.class);
    private final ScheduleClient scheduleClient = mock(ScheduleClient.class);
    private final CrewLock crewLock = mock(CrewLock.class);
    private final CrewServiceImpl service = new CrewServiceImpl(members, assignments, crewLock, scheduleClient,
            new CrewMapperImpl());

    private static final LocalDateTime DEPARTURE = LocalDateTime.of(2030, 6, 1, 9, 0);

    @Test
    void aCrewMemberCanOnlyBeAssignedInTheirOwnRole() {
        CrewMember attendant = crewMember(CrewRole.FLIGHT_ATTENDANT);
        UUID flightId = stubFlight(FlightStatus.SCHEDULED, DEPARTURE);

        assertThatThrownBy(() -> service.assignCrewToFlight(flightId,
                new FlightCrewAssignmentRequest(attendant.getId(), CrewRole.CAPTAIN)))
                .isInstanceOfSatisfying(SkylineException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        verify(assignments, never()).save(any());
    }

    @Test
    void theRosterIsCheckedAgainstTheFlightByIdUnderTheMembersLock() {
        CrewMember captain = crewMember(CrewRole.CAPTAIN);
        UUID flightId = stubFlight(FlightStatus.DELAYED, DEPARTURE);
        UUID earlier = UUID.randomUUID();
        UUID later = UUID.randomUUID();
        when(assignments.findByCrewMemberId(captain.getId()))
                .thenReturn(List.of(assignment(earlier, captain), assignment(later, captain)));
        when(assignments.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.assignCrewToFlight(flightId, new FlightCrewAssignmentRequest(captain.getId(), CrewRole.CAPTAIN));

        var order = inOrder(crewLock, scheduleClient);
        order.verify(crewLock).lock(captain.getId());
        order.verify(scheduleClient).overlapping(new ScheduleClient.Overlap(flightId, List.of(earlier, later)));
        verify(scheduleClient, never()).getFlight(earlier);
        verify(assignments).save(any());
    }

    @Test
    void aLongRosterIsCheckedInBoundedBatches() {
        CrewMember captain = crewMember(CrewRole.CAPTAIN);
        UUID flightId = stubFlight(FlightStatus.SCHEDULED, DEPARTURE);
        List<FlightCrew> history = java.util.stream.IntStream.range(0, 2500)
                .mapToObj(i -> assignment(UUID.randomUUID(), captain)).toList();
        when(assignments.findByCrewMemberId(captain.getId())).thenReturn(history);
        when(assignments.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.assignCrewToFlight(flightId, new FlightCrewAssignmentRequest(captain.getId(), CrewRole.CAPTAIN));

        var requests = org.mockito.ArgumentCaptor.forClass(ScheduleClient.Overlap.class);
        verify(scheduleClient, org.mockito.Mockito.times(3)).overlapping(requests.capture());
        assertThat(requests.getAllValues()).extracting(r -> r.flightIds().size()).containsExactly(1000, 1000, 500);
    }

    @Test
    void anOverlappingFlightBlocksTheAssignmentAndIsNamed() {
        CrewMember captain = crewMember(CrewRole.CAPTAIN);
        UUID flightId = stubFlight(FlightStatus.SCHEDULED, DEPARTURE);
        when(assignments.findByCrewMemberId(captain.getId()))
                .thenReturn(List.of(assignment(UUID.randomUUID(), captain)));
        when(scheduleClient.overlapping(any())).thenReturn(List.of("SK777"));

        assertThatThrownBy(() -> service.assignCrewToFlight(flightId,
                new FlightCrewAssignmentRequest(captain.getId(), CrewRole.CAPTAIN)))
                .isInstanceOfSatisfying(SkylineException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getMessage()).isEqualTo("Crew member already flies SK777 at that time");
                });
        verify(assignments, never()).save(any());
    }

    @Test
    void aFirstAssignmentNeedsNoOverlapCheck() {
        CrewMember captain = crewMember(CrewRole.CAPTAIN);
        UUID flightId = stubFlight(FlightStatus.SCHEDULED, DEPARTURE);
        when(assignments.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.assignCrewToFlight(flightId, new FlightCrewAssignmentRequest(captain.getId(), CrewRole.CAPTAIN));

        verify(scheduleClient, never()).overlapping(any());
    }

    @Test
    void crewIsNotRosteredOnAFlightThatIsOver() {
        CrewMember captain = crewMember(CrewRole.CAPTAIN);
        for (FlightStatus over : new FlightStatus[] {FlightStatus.CANCELLED, FlightStatus.DEPARTED,
                FlightStatus.ARRIVED}) {
            UUID flightId = stubFlight(over, DEPARTURE);

            assertThatThrownBy(() -> service.assignCrewToFlight(flightId,
                    new FlightCrewAssignmentRequest(captain.getId(), CrewRole.CAPTAIN)))
                    .isInstanceOfSatisfying(SkylineException.class,
                            ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        }
        verify(assignments, never()).save(any());
    }

    @Test
    void theManifestIsFixedOnceTheFlightHasLeft() {
        UUID departed = stubFlight(FlightStatus.DEPARTED, DEPARTURE);
        UUID boarding = stubFlight(FlightStatus.BOARDING, DEPARTURE);
        UUID member = UUID.randomUUID();

        assertThatThrownBy(() -> service.removeCrewFromFlight(departed, member))
                .isInstanceOfSatisfying(SkylineException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(assignments, never()).deleteByFlightIdAndCrewMemberId(departed, member);

        service.removeCrewFromFlight(boarding, member); // a mistake made while boarding can still be undone
        verify(assignments).deleteByFlightIdAndCrewMemberId(boarding, member);
    }

    // ------------------------------------------------------------------ the check before boarding and departure

    @Test
    void aRescheduledFlightOverlappingAnotherOfACrewMembersFlightsFailsTheCheckNamingBoth() {
        UUID flightId = stubFlight(FlightStatus.SCHEDULED, DEPARTURE);
        CrewMember captain = named(crewMember(CrewRole.CAPTAIN), "Ada", "Lovelace", "E100");
        CrewMember firstOfficer = named(crewMember(CrewRole.FIRST_OFFICER), "Alan", "Turing", "E200");
        rostered(flightId, captain, firstOfficer);
        UUID other = UUID.randomUUID(); // moved (or delayed) into this flight's time after she was rostered
        when(assignments.findByCrewMemberId(captain.getId()))
                .thenReturn(List.of(assignment(flightId, captain), assignment(other, captain)));
        when(scheduleClient.overlapping(new ScheduleClient.Overlap(flightId, List.of(other))))
                .thenReturn(List.of("SK777"));

        assertThatThrownBy(() -> service.validateCrewForFlight(flightId))
                .isInstanceOfSatisfying(SkylineException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getMessage()).isEqualTo("Ada Lovelace (E100) also flies SK777 at that time");
                });
    }

    @Test
    void aLicenseExpiringBeforeTheDelayedDepartureFailsTheCheck() {
        // Scheduled late on 1 June, now expected after midnight: the license is valid on the 1st only.
        LocalDateTime departure = LocalDateTime.of(2030, 6, 1, 23, 0);
        UUID flightId = UUID.randomUUID();
        when(scheduleClient.getFlight(flightId)).thenReturn(FlightResponse.builder().id(flightId)
                .flightNumber("SK100").status(FlightStatus.DELAYED).departureTime(departure)
                .arrivalTime(departure.plusHours(4)).estimatedDepartureTime(departure.plusHours(2)).build());
        CrewMember captain = named(crewMember(CrewRole.CAPTAIN), "Ada", "Lovelace", "E100");
        CrewMember firstOfficer = named(crewMember(CrewRole.FIRST_OFFICER), "Alan", "Turing", "E200");
        firstOfficer.setLicenseExpiryDate(LocalDate.of(2030, 6, 1));
        rostered(flightId, captain, firstOfficer);

        assertThatThrownBy(() -> service.validateCrewForFlight(flightId))
                .isInstanceOfSatisfying(SkylineException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getMessage()).isEqualTo(
                            "Alan Turing (E200)'s license expires on 2030-06-01, before SK100 departs on 2030-06-02");
                });
    }

    @Test
    void aFitCrewWithNoOtherFlightThenPassesTheCheck() {
        UUID flightId = stubFlight(FlightStatus.BOARDING, DEPARTURE);
        CrewMember captain = named(crewMember(CrewRole.CAPTAIN), "Ada", "Lovelace", "E100");
        CrewMember firstOfficer = named(crewMember(CrewRole.FIRST_OFFICER), "Alan", "Turing", "E200");
        rostered(flightId, captain, firstOfficer);
        UUID other = UUID.randomUUID();
        when(assignments.findByCrewMemberId(captain.getId()))
                .thenReturn(List.of(assignment(flightId, captain), assignment(other, captain)));

        service.validateCrewForFlight(flightId);

        verify(scheduleClient).overlapping(new ScheduleClient.Overlap(flightId, List.of(other)));
    }

    @Test
    void aFlightWithoutBothPilotsFailsTheCheck() {
        UUID flightId = stubFlight(FlightStatus.SCHEDULED, DEPARTURE);
        rostered(flightId, crewMember(CrewRole.CAPTAIN));

        assertThatThrownBy(() -> service.validateCrewForFlight(flightId))
                .isInstanceOf(SkylineException.class)
                .hasMessageContaining("CAPTAIN and one FIRST_OFFICER");
    }

    private void rostered(UUID flightId, CrewMember... crew) {
        when(assignments.findByFlightId(flightId))
                .thenReturn(Arrays.stream(crew).map(member -> assignment(flightId, member)).toList());
    }

    private static CrewMember named(CrewMember member, String firstName, String lastName, String employeeNumber) {
        member.setFirstName(firstName);
        member.setLastName(lastName);
        member.setEmployeeNumber(employeeNumber);
        return member;
    }

    private CrewMember crewMember(CrewRole role) {
        CrewMember member = new CrewMember();
        member.setId(UUID.randomUUID());
        member.setRole(role);
        member.setLicenseExpiryDate(LocalDate.of(2035, 1, 1));
        when(members.findById(member.getId())).thenReturn(Optional.of(member));
        return member;
    }

    private UUID stubFlight(FlightStatus status, LocalDateTime departure) {
        UUID id = UUID.randomUUID();
        when(scheduleClient.getFlight(id)).thenReturn(FlightResponse.builder().id(id).status(status)
                .departureTime(departure).arrivalTime(departure.plusHours(4)).build());
        return id;
    }

    private static FlightCrew assignment(UUID flightId, CrewMember member) {
        FlightCrew assignment = new FlightCrew();
        assignment.setFlightId(flightId);
        assignment.setCrewMember(member);
        assignment.setRole(member.getRole());
        return assignment;
    }

    @Test
    void duplicateEmployeeNumberIsA409WithAClearMessage() {
        when(members.existsByEmployeeNumberIgnoreCase("E100")).thenReturn(true);

        assertThatThrownBy(() -> service.addCrewMember(request("E100")))
                .isInstanceOf(SkylineException.class)
                .hasMessage("Employee number already exists")
                .extracting(e -> ((SkylineException) e).getStatus()).isEqualTo(HttpStatus.CONFLICT);
        verify(members, never()).save(any());
    }

    @Test
    void aUserCanOnlyBeOneCrewMember() {
        CrewMemberRequest request = request("E101");
        when(members.existsByUserId(request.userId())).thenReturn(true);

        assertThatThrownBy(() -> service.addCrewMember(request))
                .isInstanceOf(SkylineException.class)
                .extracting(e -> ((SkylineException) e).getStatus()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void addsANewCrewMember() {
        when(members.save(any())).thenAnswer(inv -> inv.getArgument(0));

        CrewMemberResponse response = service.addCrewMember(request("E102"));

        assertThat(response.employeeNumber()).isEqualTo("E102");
        assertThat(response.role()).isEqualTo(CrewRole.CAPTAIN);
    }

    @Test
    void anEmployeeNumberIsTrimmedBeforeTheUniquenessCheckAndBeforeSaving() {
        when(members.existsByEmployeeNumberIgnoreCase("E100")).thenReturn(true);

        assertThatThrownBy(() -> service.addCrewMember(request(" E100 ")))
                .isInstanceOf(SkylineException.class)
                .hasMessage("Employee number already exists");

        when(members.save(any())).thenAnswer(inv -> inv.getArgument(0));
        assertThat(service.addCrewMember(request("  E103 ")).employeeNumber()).isEqualTo("E103");
        verify(members).existsByEmployeeNumberIgnoreCase("E103");
    }

    @Test
    @SuppressWarnings("unchecked")
    void listingSortsByLastNameThenFirstName() {
        CrewMember member = new CrewMember();
        member.setEmployeeNumber("E1");
        member.setLastName("Lovelace");
        when(members.findAll(any(Specification.class), any(Sort.class))).thenReturn(List.of(member));

        assertThat(service.listCrewMembers(CrewRole.CAPTAIN, "love")).extracting(CrewMemberResponse::lastName)
                .containsExactly("Lovelace");
        verify(members).findAll(any(Specification.class), eq(Sort.by(Sort.Order.asc("lastName").ignoreCase(),
                Sort.Order.asc("firstName").ignoreCase(), Sort.Order.asc("employeeNumber"))));
    }

    @Test
    void unknownCrewMemberIsA404() {
        UUID id = UUID.randomUUID();
        when(members.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getCrewMember(id)).isInstanceOf(ResourceNotFoundException.class);
    }

    private static CrewMemberRequest request(String employeeNumber) {
        return new CrewMemberRequest(UUID.randomUUID(), employeeNumber, "Ada", "Lovelace", CrewRole.CAPTAIN,
                "LIC-1", LocalDate.of(2035, 1, 1));
    }
}
