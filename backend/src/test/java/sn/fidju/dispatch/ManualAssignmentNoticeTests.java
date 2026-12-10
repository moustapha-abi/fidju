package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import sn.fidju.account.Role;
import sn.fidju.ride.RideOrigin;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideStatus;
import sn.fidju.ride.RideStatusChanged;

/**
 * Aiguillage de {@code RIDE_ASSIGNED} (L1-DSP-02), sans base : seule l'attribution d'une course par un opérateur
 * ({@code DISPATCH_OPERATEUR} → {@code ACCEPTEE}) publie, avec la révision de la vue du chauffeur.
 *
 * <p><strong>Données de test fictives</strong> : identifiants fixes, vue de course minimale.
 */
class ManualAssignmentNoticeTests {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-0000000008a1");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-0000000008a2");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000008a3");
    private static final UUID OPERATOR = UUID.fromString("0190d0a0-0000-7000-8000-0000000008a4");

    private final RideQueries rides = mock(RideQueries.class);
    private final DispatchRealtime realtime = mock(DispatchRealtime.class);
    private final ManualAssignmentNotice notice = new ManualAssignmentNotice(rides, realtime);

    @Test
    void aRideAssignedByAnOperatorIsPublishedToItsDriverWithTheRevisionOfTheDriverView() throws Exception {
        JsonNode view = JSON.readTree("{\"id\":\"" + RIDE + "\",\"revision\":5,\"status\":\"ACCEPTEE\"}");
        when(rides.findForDriver(RIDE, DRIVER, VEHICLE)).thenReturn(Optional.of(view));

        notice.on(assigned(RideStatus.DISPATCH_OPERATEUR, RideStatus.ACCEPTEE, Role.OPERATOR, 2L));

        verify(realtime).rideAssigned(DRIVER, VEHICLE, RIDE, 5L, OPERATOR, "OPERATOR", view);
    }

    @Test
    void theRevisionOfTheEventIsUsedWhenTheViewHasNone() throws Exception {
        JsonNode view = JSON.readTree("{\"id\":\"" + RIDE + "\"}");
        when(rides.findForDriver(RIDE, DRIVER, VEHICLE)).thenReturn(Optional.of(view));

        notice.on(assigned(RideStatus.DISPATCH_OPERATEUR, RideStatus.ACCEPTEE, Role.OPERATOR, 7L));

        verify(realtime).rideAssigned(DRIVER, VEHICLE, RIDE, 7L, OPERATOR, "OPERATOR", view);
    }

    /** Un autre auteur (le chauffeur qui accepte une proposition, le système) ne déclenche rien. */
    @ParameterizedTest(name = "auteur {0}")
    @EnumSource(value = Role.class, names = "OPERATOR", mode = EnumSource.Mode.EXCLUDE)
    void aTransitionByAnotherRoleIsIgnored(Role role) {
        notice.on(assigned(RideStatus.DISPATCH_OPERATEUR, RideStatus.ACCEPTEE, role, 2L));

        verifyNoInteractions(rides, realtime);
    }

    @ParameterizedTest(name = "vers {0}")
    @EnumSource(value = RideStatus.class, names = "ACCEPTEE", mode = EnumSource.Mode.EXCLUDE)
    void onlyTheTransitionFromTheOperatorQueueToAcceptedIsConcerned(RideStatus to) {
        notice.on(assigned(RideStatus.DISPATCH_OPERATEUR, to, Role.OPERATOR, 2L));
        notice.on(assigned(RideStatus.RECHERCHE, RideStatus.ACCEPTEE, Role.OPERATOR, 2L));

        verifyNoInteractions(rides, realtime);
    }

    @Test
    void aSystemTransitionOrOneWithoutDriverIsIgnored() {
        notice.on(new RideStatusChanged(RIDE, 2L, 2L, RideOrigin.OPERATEUR, RideStatus.DISPATCH_OPERATEUR,
                RideStatus.ACCEPTEE, null, null, DRIVER, VEHICLE, null, Instant.now()));
        notice.on(new RideStatusChanged(RIDE, 2L, 2L, RideOrigin.OPERATEUR, RideStatus.DISPATCH_OPERATEUR,
                RideStatus.ACCEPTEE, new RideStatusChanged.Actor(OPERATOR, Role.OPERATOR), null, null, null, null,
                Instant.now()));

        verifyNoInteractions(rides, realtime);
    }

    @Test
    void nothingIsPublishedWhenTheDriverViewIsNotFound() {
        when(rides.findForDriver(RIDE, DRIVER, VEHICLE)).thenReturn(Optional.empty());

        notice.on(assigned(RideStatus.DISPATCH_OPERATEUR, RideStatus.ACCEPTEE, Role.OPERATOR, 2L));

        verifyNoInteractions(realtime);
    }

    /** Un échec de préparation ne remonte jamais à l'attribution (la transaction de l'opérateur n'est pas annulée). */
    @Test
    void aFailureNeverReachesTheAssignment() throws Exception {
        JsonNode view = JSON.readTree("{\"revision\":2}");
        when(rides.findForDriver(RIDE, DRIVER, VEHICLE)).thenReturn(Optional.of(view));
        doThrow(new IllegalStateException("échec simulé")).when(realtime)
                .rideAssigned(any(), any(), any(), anyLong(), any(), anyString(), any());

        assertThatCode(() -> notice.on(assigned(RideStatus.DISPATCH_OPERATEUR, RideStatus.ACCEPTEE, Role.OPERATOR, 2L)))
                .doesNotThrowAnyException();
    }

    private static RideStatusChanged assigned(RideStatus from, RideStatus to, Role role, long revision) {
        return new RideStatusChanged(RIDE, 2L, revision, RideOrigin.OPERATEUR, from, to,
                new RideStatusChanged.Actor(OPERATOR, role), null, DRIVER, VEHICLE, UUID.randomUUID(), Instant.now());
    }
}
