package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.mockito.invocation.Invocation;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.support.NativeMessageHeaderAccessor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Envoi après validation de la transaction ({@code docs/conception/evenements-modules.md}, règle 8), sans base : la
 * synchronisation des transactions est ouverte et close à la main, comme le ferait le gestionnaire de transactions.
 */
class RealtimePublisherTests {

    private static final Instant NOW = Instant.parse("2026-11-08T10:00:00.123456Z");
    private static final String DESTINATION = "/topic/fleet/positions";

    private final SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
    private final RealtimePublisher publisher =
            new RealtimePublisher(messaging, new IdGenerator(), Clock.fixed(NOW, ZoneOffset.UTC));

    @AfterEach
    void closeSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void aMessageIsSentOnlyAfterTheCommit() {
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit(DESTINATION, "VEHICLE_POSITION", Map.of("vehicleId", "v"));
        verify(messaging, never()).convertAndSend(anyString(), any(Object.class));

        complete(true);

        ArgumentCaptor<Object> sent = ArgumentCaptor.forClass(Object.class);
        verify(messaging).convertAndSend(eq(DESTINATION), sent.capture());
        RealtimeMessage message = (RealtimeMessage) sent.getValue();
        assertThat(message.type()).isEqualTo("VEHICLE_POSITION");
        assertThat(message.messageId().version()).isEqualTo(7);
        assertThat(message.sentAt()).isEqualTo(Instant.parse("2026-11-08T10:00:00.123Z"));
        assertThat(message.data()).isEqualTo(Map.of("vehicleId", "v"));
    }

    @Test
    void nothingIsSentWhenTheTransactionIsRolledBack() {
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit(DESTINATION, "VEHICLE_POSITION", Map.of("vehicleId", "v"));
        complete(false);

        verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
    }

    @Test
    void outsideATransactionTheMessageIsSentAtOnce() {
        publisher.publishAfterCommit(DESTINATION, "VEHICLE_POSITION", Map.of("vehicleId", "v"));

        verify(messaging).convertAndSend(eq(DESTINATION), any(Object.class));
    }

    /** Un échec du courtier ne remonte pas : la transaction est déjà validée. */
    @Test
    void aBrokerFailureIsNotRaised() {
        doThrow(new IllegalStateException("courtier arrêté"))
                .when(messaging).convertAndSend(anyString(), any(Object.class));

        publisher.publishAfterCommit(DESTINATION, "VEHICLE_POSITION", Map.of("vehicleId", "v"));

        verify(messaging).convertAndSend(eq(DESTINATION), any(Object.class));
    }

    /** Plusieurs destinations : un seul message (même identifiant, même contenu), envoyé sur chacune, après la validation. */
    @Test
    void oneMessageIsSentOnEveryDestinationWithTheSameIdAfterTheCommit() {
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit(List.of(DESTINATION, "/topic/autre"), "RIDE_UPDATED", Map.of("rideId", "r"));
        verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
        complete(true);

        ArgumentCaptor<Object> first = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> second = ArgumentCaptor.forClass(Object.class);
        verify(messaging).convertAndSend(eq(DESTINATION), first.capture());
        verify(messaging).convertAndSend(eq("/topic/autre"), second.capture());
        assertThat(first.getValue()).isEqualTo(second.getValue());
        assertThat(((RealtimeMessage) first.getValue()).type()).isEqualTo("RIDE_UPDATED");
    }

    @Test
    void nothingIsSentOnAnyDestinationWhenTheTransactionIsRolledBack() {
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit(List.of(DESTINATION, "/topic/autre"), "RIDE_UPDATED", Map.of("rideId", "r"));
        complete(false);

        verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
    }

    /** Un échec du courtier sur la première destination n'empêche pas l'envoi sur la suivante. */
    @Test
    void aBrokerFailureOnOneDestinationDoesNotStopTheOthers() {
        doThrow(new IllegalStateException("courtier arrêté"))
                .when(messaging).convertAndSend(eq(DESTINATION), any(Object.class));

        publisher.publishAfterCommit(List.of(DESTINATION, "/topic/autre"), "RIDE_UPDATED", Map.of("rideId", "r"));

        verify(messaging).convertAndSend(eq("/topic/autre"), any(Object.class));
    }

    /**
     * Un message à vues par catégorie : un seul {@code messageId} et un seul {@code sentAt} pour toutes les vues, chaque
     * vue envoyée avec l'en-tête interne de sa catégorie, après la fin de la transaction seulement.
     */
    @Test
    void theViewsOfOneMessageShareItsIdentityAndEachCarriesItsCategoryHeader() {
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit(
                "RIDE_UPDATED",
                List.of(
                        new RealtimePublisher.Delivery(
                                RealtimeAudience.BACK_OFFICE, List.of(DESTINATION, "/topic/autre"), Map.of("vue", "bo")),
                        new RealtimePublisher.Delivery(
                                RealtimeAudience.PASSENGER, List.of("/topic/autre"), Map.of("vue", "passager"))));
        verify(messaging, never()).convertAndSend(anyString(), any(Object.class), anyMap());
        complete(true);

        // Ordre d'envoi : vue du back-office sur ses deux destinations, puis vue du passager.
        List<Object[]> calls = Mockito.mockingDetails(messaging).getInvocations().stream()
                .filter(call -> call.getMethod().getName().equals("convertAndSend") && call.getArguments().length == 3)
                .map(Invocation::getArguments)
                .toList();
        assertThat(calls).hasSize(3);
        assertThat(calls.get(0)[0]).isEqualTo(DESTINATION);
        assertThat(calls.get(1)[0]).isEqualTo("/topic/autre");
        assertThat(calls.get(2)[0]).isEqualTo("/topic/autre");
        assertCategoryHeader(calls.get(0)[2], "BACK_OFFICE");
        assertCategoryHeader(calls.get(1)[2], "BACK_OFFICE");
        assertCategoryHeader(calls.get(2)[2], "PASSENGER");
        RealtimeMessage backOffice = (RealtimeMessage) calls.get(0)[1];
        RealtimeMessage onOther = (RealtimeMessage) calls.get(1)[1];
        RealtimeMessage passenger = (RealtimeMessage) calls.get(2)[1];
        assertThat(onOther).isEqualTo(backOffice);
        assertThat(passenger.type()).isEqualTo("RIDE_UPDATED");
        assertThat(passenger.messageId()).isEqualTo(backOffice.messageId());
        assertThat(passenger.messageId().version()).isEqualTo(7);
        assertThat(passenger.sentAt()).isEqualTo(backOffice.sentAt());
        assertThat(backOffice.data()).isEqualTo(Map.of("vue", "bo"));
        assertThat(passenger.data()).isEqualTo(Map.of("vue", "passager"));
    }

    /**
     * L'en-tête de catégorie est un en-tête de message Spring, jamais un en-tête natif STOMP : SimpMessagingTemplate
     * écrit en natif toute Map simple, et l'en-tête serait alors envoyé au client et illisible par le filtre.
     */
    private static void assertCategoryHeader(Object headers, String audience) {
        MessageHeaders messageHeaders = (MessageHeaders) headers;
        assertThat(messageHeaders.get(RealtimeAudience.HEADER)).isEqualTo(audience);
        Object nativeHeaders = messageHeaders.get(NativeMessageHeaderAccessor.NATIVE_HEADERS);
        assertThat(nativeHeaders instanceof Map<?, ?> natives && natives.containsKey(RealtimeAudience.HEADER))
                .isFalse();
    }

    @Test
    void theViewsOfARolledBackTransactionAreNeverSent() {
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit(
                "RIDE_UPDATED",
                List.of(new RealtimePublisher.Delivery(RealtimeAudience.PASSENGER, List.of(DESTINATION), Map.of("a", "b"))));
        complete(false);

        verify(messaging, never()).convertAndSend(anyString(), any(Object.class), anyMap());
    }

    @Test
    void aFailingDestinationDoesNotStopTheOtherViews() {
        TransactionSynchronizationManager.initSynchronization();
        doThrow(new IllegalStateException("courtier arrêté"))
                .when(messaging).convertAndSend(eq(DESTINATION), any(Object.class), anyMap());

        publisher.publishAfterCommit(
                "RIDE_UPDATED",
                List.of(
                        new RealtimePublisher.Delivery(RealtimeAudience.BACK_OFFICE, List.of(DESTINATION), Map.of("a", "b")),
                        new RealtimePublisher.Delivery(RealtimeAudience.PASSENGER, List.of("/topic/autre"), Map.of("a", "c"))));
        complete(true);

        verify(messaging).convertAndSend(eq("/topic/autre"), any(Object.class), anyMap());
    }

    /** Message personnel d'une proposition : le véhicule destinataire est un en-tête de message, jamais natif. */
    @Test
    void aPersonalMessageForAVehicleCarriesItAsAMessageHeaderNeverANativeOne() {
        java.util.UUID vehicle = java.util.UUID.fromString("0190d0a0-0000-7000-8000-0000000007e1");

        publisher.publishToUserAfterCommit("compte", "/queue/dispatch/offers", "DISPATCH_OFFER", Map.of("a", "b"), vehicle);

        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Map> headers = ArgumentCaptor.forClass(Map.class);
        verify(messaging).convertAndSendToUser(
                eq("compte"), eq("/queue/dispatch/offers"), any(Object.class), headers.capture());
        MessageHeaders sent = (MessageHeaders) headers.getValue();
        assertThat(sent.get(RealtimeAudience.VEHICLE_HEADER)).isEqualTo(vehicle.toString());
        Object nativeHeaders = sent.get(NativeMessageHeaderAccessor.NATIVE_HEADERS);
        assertThat(nativeHeaders instanceof Map<?, ?> natives && natives.containsKey(RealtimeAudience.VEHICLE_HEADER))
                .isFalse();
    }

    /** Sans véhicule : aucune restriction, aucun en-tête (envoi personnel d'origine). */
    @Test
    void aPersonalMessageWithoutVehicleCarriesNoHeader() {
        publisher.publishToUserAfterCommit("compte", "/queue/dispatch/offers", "DISPATCH_OFFER", Map.of("a", "b"));

        verify(messaging).convertAndSendToUser(eq("compte"), eq("/queue/dispatch/offers"), any(Object.class));
        verify(messaging, never()).convertAndSendToUser(
                anyString(), anyString(), any(Object.class), anyMap());
    }

    /** Fin de transaction telle que la joue le gestionnaire : {@code afterCommit} seulement si elle est validée. */
    private static void complete(boolean committed) {
        var synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        for (TransactionSynchronization synchronization : synchronizations) {
            if (committed) {
                synchronization.afterCommit();
            }
            synchronization.afterCompletion(committed
                    ? TransactionSynchronization.STATUS_COMMITTED
                    : TransactionSynchronization.STATUS_ROLLED_BACK);
        }
    }
}
