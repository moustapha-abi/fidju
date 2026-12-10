package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import sn.fidju.shared.RealtimePublisher;

/**
 * Composant de publication de {@code RIDE_ASSIGNED} (L1-DSP-02), sans courtier : le message part après validation
 * ({@code publishToUserAfterCommit}), à la file personnelle du seul chauffeur attribué, restreint à son véhicule, et
 * son contenu a la forme de {@code docs/api/websocket.md}, section 3.6.
 *
 * <p><strong>Données de test fictives</strong> : identifiants fixes, vue de course minimale.
 */
class DispatchRealtimeRideAssignedTests {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UUID RIDE = UUID.fromString("0190d0a0-0000-7000-8000-0000000009a1");
    private static final UUID DRIVER = UUID.fromString("0190d0a0-0000-7000-8000-0000000009a2");
    private static final UUID VEHICLE = UUID.fromString("0190d0a0-0000-7000-8000-0000000009a3");
    private static final UUID OPERATOR = UUID.fromString("0190d0a0-0000-7000-8000-0000000009a4");

    private final RealtimePublisher publisher = mock(RealtimePublisher.class);
    private final DispatchRealtime realtime = new DispatchRealtime(publisher);

    @Test
    void theMessageGoesToTheAssignedDriverQueueRestrictedToHisVehicleAfterCommit() throws Exception {
        JsonNode ride = JSON.readTree("{\"id\":\"" + RIDE + "\",\"revision\":5}");

        realtime.rideAssigned(DRIVER, VEHICLE, RIDE, 5L, OPERATOR, "OPERATOR", ride);

        ArgumentCaptor<Object> data = ArgumentCaptor.forClass(Object.class);
        // Méthode « après validation » : rien n'est envoyé si la transaction est annulée (RealtimePublisherTests).
        verify(publisher).publishToUserAfterCommit(
                eq(DRIVER.toString()), eq("/queue/dispatch/offers"), eq("RIDE_ASSIGNED"), data.capture(), eq(VEHICLE));
        JsonNode body = JSON.valueToTree(data.getValue());
        assertThat(body.fieldNames()).toIterable().containsExactlyInAnyOrder("rideId", "revision", "assignedBy", "ride");
        assertThat(body.path("rideId").asText()).isEqualTo(RIDE.toString());
        assertThat(body.path("revision").asLong()).isEqualTo(5L);
        assertThat(body.path("assignedBy").path("userId").asText()).isEqualTo(OPERATOR.toString());
        assertThat(body.path("assignedBy").path("role").asText()).isEqualTo("OPERATOR");
        assertThat(body.path("assignedBy").size()).isEqualTo(2);
        assertThat(body.path("ride")).isEqualTo(ride);
    }

    @Test
    void aVehicleIsRequired() {
        assertThatThrownBy(
                        () -> realtime.rideAssigned(DRIVER, null, RIDE, 1L, OPERATOR, "OPERATOR", JSON.createObjectNode()))
                .isInstanceOf(NullPointerException.class);
    }
}
