package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.fleet.FleetService;
import sn.fidju.fleet.MaintenancePlanService;
import sn.fidju.tracking.AlertRepository.MaintenanceDue;
import sn.fidju.tracking.AlertRepository.StoredAlert;

/**
 * Nature de l'entretien dans les alertes ({@code Alert.maintenancePlanLabel}, contrat 3.6.0, L1-FLT-02), sans base :
 * libellés lus par l'API publique du module Flotte en une seule lecture groupée par page, jamais pour une page sans
 * alerte {@code MAINTENANCE_DUE}, et {@code null} pour les autres types.
 */
class AlertServiceTests {

    private static final Instant AT = Instant.parse("2026-11-07T08:00:00Z");
    private static final AlertReader OPERATOR = new AlertReader(UUID.randomUUID(), Set.of(Role.OPERATOR));

    private final AlertRepository alerts = mock(AlertRepository.class);
    private final FleetService fleet = mock(FleetService.class);
    private final MaintenancePlanService plans = mock(MaintenancePlanService.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final AlertMessages messages = mock(AlertMessages.class);
    private final AlertService service = new AlertService(
            alerts, new AlertViews(fleet, plans, users), messages, Clock.fixed(AT.plusSeconds(60), ZoneOffset.UTC));

    @Test
    @SuppressWarnings("unchecked")
    void theLabelsOfAPageAreReadInOneGroupedCall() {
        UUID planA = UUID.randomUUID();
        UUID planB = UUID.randomUUID();
        StoredAlert dueA = maintenanceDue(planA, 30);
        StoredAlert silent = silent(20);
        StoredAlert dueB = maintenanceDue(planB, 10);
        // Deux alertes du même plan (une résolue, une ouverte) : un seul identifiant demandé pour lui.
        StoredAlert dueAAgain = maintenanceDue(planA, 5);
        when(alerts.page(any(), anyInt())).thenReturn(List.of(dueAAgain, dueB, silent, dueA));
        when(plans.planLabels(anyCollection())).thenReturn(Map.of(planA, "Vidange", planB, "Freins"));

        Alert.Page page = service.list(OPERATOR, Set.of(), Set.of(), null, null, null);

        ArgumentCaptor<Collection<UUID>> asked = ArgumentCaptor.forClass(Collection.class);
        verify(plans, times(1)).planLabels(asked.capture());
        assertThat(asked.getValue()).containsExactlyInAnyOrder(planA, planB);
        assertThat(page.items()).extracting(Alert::maintenancePlanLabel)
                .containsExactly("Vidange", "Freins", null, "Vidange");
    }

    @Test
    void aPageWithoutMaintenanceDueAlertDoesNotReadThePlans() {
        when(alerts.page(any(), anyInt())).thenReturn(List.of(silent(10)));

        Alert.Page page = service.list(OPERATOR, Set.of(), Set.of(), null, null, null);

        verify(plans, never()).planLabels(anyCollection());
        assertThat(page.items()).extracting(Alert::maintenancePlanLabel).containsExactly((String) null);
    }

    @Test
    void getAlertRendersTheCurrentLabelOfThePlan() {
        UUID plan = UUID.randomUUID();
        StoredAlert due = maintenanceDue(plan, 10);
        when(alerts.find(due.id())).thenReturn(Optional.of(due));
        when(plans.planLabels(anyCollection())).thenReturn(Map.of(plan, "Vidange"));

        assertThat(service.get(OPERATOR, due.id()).maintenancePlanLabel()).isEqualTo("Vidange");

        // Libellé corrigé dans le plan : la lecture suivante le rend, rien n'est recopié dans l'alerte.
        when(plans.planLabels(anyCollection())).thenReturn(Map.of(plan, "Vidange et filtre"));
        assertThat(service.get(OPERATOR, due.id()).maintenancePlanLabel()).isEqualTo("Vidange et filtre");
    }

    // ---------------------------------------------------------------- accusé de réception

    @Test
    void acknowledgeWritesTheAuthorItsRoleAndTheServerTime() {
        StoredAlert open = silent(10);
        StoredAlert acknowledged = withStatus(open, AlertStatus.ACKNOWLEDGED);
        when(alerts.find(open.id())).thenReturn(Optional.of(open), Optional.of(acknowledged));
        when(alerts.acknowledge(any(), any(), any(), any(), any())).thenReturn(true);

        Alert alert = service.acknowledge(OPERATOR, open.id(), AlertAcknowledgement.of("Pris en charge"));

        verify(alerts).acknowledge(open.id(), AT.plusSeconds(60), OPERATOR.userId(), "OPERATOR", "Pris en charge");
        assertThat(alert.status()).isEqualTo(AlertStatus.ACKNOWLEDGED);
        // ALERT_UPDATED préparé avec la vue même de la réponse (websocket.md, section 3.3).
        verify(messages).updated(alert);
    }

    @Test
    void anInvisibleTypeIsNotFoundAndNothingIsWritten() {
        StoredAlert licence = new StoredAlert(UUID.randomUUID(), AlertType.DRIVER_LICENSE_EXPIRING, AlertStatus.OPEN,
                null, null, null, null, null, null, AT, null, null, null, null, null, null);
        when(alerts.find(licence.id())).thenReturn(Optional.of(licence));

        assertThatThrownBy(() -> service.acknowledge(OPERATOR, licence.id(), AlertAcknowledgement.NONE))
                .isInstanceOfSatisfying(AlertException.class,
                        e -> assertThat(e.code()).isEqualTo(AlertException.Code.RESOURCE_NOT_FOUND));
        verify(alerts, never()).acknowledge(any(), any(), any(), any(), any());
        verifyNoInteractions(messages);
    }

    @Test
    void anAlertAcknowledgedOrResolvedMeanwhileIsAConflict() {
        // Lue OPEN, mais close par le retour des positions avant la mise à jour conditionnelle.
        StoredAlert open = silent(10);
        when(alerts.find(open.id())).thenReturn(Optional.of(open), Optional.of(withStatus(open, AlertStatus.RESOLVED)));
        when(alerts.acknowledge(any(), any(), any(), any(), any())).thenReturn(false);

        assertThatThrownBy(() -> service.acknowledge(OPERATOR, open.id(), AlertAcknowledgement.NONE))
                .isInstanceOfSatisfying(AlertException.class, e -> {
                    assertThat(e.code()).isEqualTo(AlertException.Code.ALERT_ALREADY_ACKNOWLEDGED);
                    assertThat(e.getMessage()).isEqualTo(AlertException.ALREADY_RESOLVED);
                });
        // Refus : rien n'a changé, aucun message.
        verifyNoInteractions(messages);
    }

    private static StoredAlert withStatus(StoredAlert alert, AlertStatus status) {
        return new StoredAlert(alert.id(), alert.type(), status, alert.vehicleId(), alert.driverId(), alert.shiftId(),
                alert.rideId(), alert.position(), alert.positionRecordedAt(), alert.createdAt(),
                status == AlertStatus.OPEN ? null : AT, null, null, null,
                status == AlertStatus.RESOLVED ? AT : null, alert.maintenanceDue());
    }

    private static StoredAlert maintenanceDue(UUID planId, long secondsAgo) {
        return new StoredAlert(UUID.randomUUID(), AlertType.MAINTENANCE_DUE, AlertStatus.OPEN, null, null, null, null,
                null, null, AT.minusSeconds(secondsAgo), null, null, null, null, null,
                new MaintenanceDue(planId, 5_000L, null, null));
    }

    private static StoredAlert silent(long secondsAgo) {
        return new StoredAlert(UUID.randomUUID(), AlertType.TABLET_SILENT, AlertStatus.OPEN, null, null, null, null,
                null, null, AT.minusSeconds(secondsAgo), null, null, null, null, null, null);
    }
}
