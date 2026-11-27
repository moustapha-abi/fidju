package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.notification.RecordingSmsGateway;
import sn.fidju.notification.RecordingSmsGateway.Sent;
import sn.fidju.shared.RealtimePublisher;

/**
 * Envoi du SMS d'escalade d'une alerte de sécurité non accusée (L1-SAF-01, partie 2b-2b) de bout en bout : tâche
 * d'envoi, module Suivi (verrou de ligne, {@code escalatedBySmsAt}, {@code ALERT_UPDATED}), module Notifications
 * (politique d'envoi des SMS réels, passerelle de test qui garde les envois) et vraie base PostgreSQL (Testcontainers),
 * sous le rôle d'exécution {@code fidju_app}. Les alertes sont écrites directement en base pour fixer leur création et
 * leur échéance ; la tâche est appelée à la main ({@link SafetyEscalationRunner#run()}), la passe planifiée étant
 * désactivée pour les tests.
 *
 * <p><strong>Données de test fictives</strong> : numéros inventés (les trois premiers sont dans la liste fermée de la
 * politique de recette), identifiants aléatoires.
 */
@SpringBootTest(
        properties = {
            "fidju.notification.sms.provider=reel-de-test",
            "fidju.notification.sms.allowed-numbers=+221770000901,+221770000902,+221770000903",
            "fidju.notification.sms.daily-cap=1000"
        })
@Import({TestDatabaseConfiguration.class, RecordingSmsGateway.Config.class})
@ExtendWith(OutputCaptureExtension.class)
class SafetyEscalationIntegrationTests {

    private static final String N1 = "+221770000901";
    private static final String N2 = "+221770000902";
    private static final String N3 = "+221770000903";
    /** Hors de la liste fermée de la politique de recette. */
    private static final String UNLISTED = "+221770000999";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SafetyEscalationRunner runner;

    @Autowired
    private RecordingSmsGateway gateway;

    @Autowired
    private ObjectMapper mapper;

    @MockitoSpyBean
    private RealtimePublisher publisher;

    @BeforeEach
    void clean() {
        gateway.reset();
        runner.forgetRetries();
        wipe();
    }

    @AfterEach
    void leaveNothing() {
        gateway.reset();
        runner.forgetRetries();
        wipe();
    }

    private void wipe() {
        // La suppression des alertes emporte, en cascade, échéances et issues.
        jdbc.update("DELETE FROM fidju.alerts");
        jdbc.update("DELETE FROM fidju.vehicles WHERE plate_number LIKE 'ZG-ESC-%'");
        TestDatabase.owner().update("DELETE FROM fidju.safety_escalation_settings");
    }

    // ---------------------------------------------------------------- envoi

    @Test
    void anOverdueUnacknowledgedAlertSendsTheSmsToEachCurrentNumberThenIsMarkedAndAnnounced(CapturedOutput output)
            throws Exception {
        settings(90, N1, N2, N3);
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(600), now.minusSeconds(510));
        Instant before = Instant.now().minusSeconds(1);

        int escalated = runner.run();

        assertThat(escalated).isEqualTo(1);
        assertThat(gateway.sent()).extracting(Sent::recipient).containsExactlyInAnyOrder(N1, N2, N3);
        // Un seul texte, celui du fichier de textes du module Notifications.
        assertThat(gateway.sent()).extracting(Sent::text).containsOnly(escalationText());
        Instant sentAt = escalatedAt(alert);
        assertThat(sentAt).isNotNull().isBetween(before, Instant.now().plusSeconds(1));
        assertThat(outcomes(alert)).containsExactly("SENT");
        // ALERT_UPDATED sur /topic/alerts, avec la vue du back-office et l'heure d'envoi.
        JsonNode data = announcedUpdate();
        assertThat(data.get("alert").get("id").asText()).isEqualTo(alert.toString());
        assertThat(data.get("alert").get("type").asText()).isEqualTo("SAFETY");
        assertThat(data.get("alert").get("status").asText()).isEqualTo("OPEN");
        assertThat(Instant.parse(data.get("alert").get("escalatedBySmsAt").asText())).isEqualTo(sentAt);
        // Aucun numéro dans les journaux de l'envoi.
        assertThat(output.getAll()).doesNotContain(N1, N2, N3, UNLISTED);
    }

    @Test
    void theSmsCarriesNeitherPositionNorAccentNorAnyPersonalData() throws Exception {
        settings(90, N1);
        Instant now = Instant.now();
        UUID alert = alertWithPosition(now.minusSeconds(600), now.minusSeconds(510));

        runner.run();

        String text = gateway.sent().get(0).text();
        assertThat(text).isEqualTo(escalationText());
        assertThat(text.length()).isLessThanOrEqualTo(160);
        // 7 bits, sans lettre accentuée ; aucun chiffre donc ni coordonnée, ni numéro, ni identifiant ; pas d'identifiant.
        assertThat(text).matches("[A-Za-z0-9 .,'!?:;()/\\-]+").doesNotContainPattern("[0-9]");
        assertThat(text).doesNotContain(alert.toString());
        assertThat(jdbc.queryForObject("SELECT position IS NOT NULL FROM fidju.alerts WHERE id = ?", Boolean.class, alert))
                .isTrue();
    }

    @Test
    void theSmsCarriesTheFleetNumberOfTheVehicleOfTheAlertAndNothingElse(CapturedOutput output) throws Exception {
        settings(90, N1);
        Instant now = Instant.now();
        UUID alert = alertOnVehicle(now.minusSeconds(600), now.minusSeconds(510), "07");

        runner.run();

        String text = gateway.sent().get(0).text();
        assertThat(text)
                .isEqualTo("Alerte de securite non prise en charge au back-office. Une personne a declenche l'alerte"
                        + " pendant une course, tricycle 07. Ouvrez le back-office tout de suite.");
        assertThat(text.length()).isLessThanOrEqualTo(160);
        assertThat(text).matches("[A-Za-z0-9 .,'!?:;()/\\-]+").doesNotContain(alert.toString());
        assertThat(outcomes(alert)).containsExactly("SENT");
        // Ni le numéro de flotte ni un numéro de téléphone dans les journaux.
        assertThat(output.getAll()).doesNotContain(N1).doesNotContain("tricycle 07");
    }

    @Test
    void anAlertWithoutVehicleOrWithoutFleetNumberGetsTheTextWithoutNumber() throws Exception {
        settings(90, N1);
        Instant now = Instant.now();
        alert(now.minusSeconds(600), now.minusSeconds(510));
        alertOnVehicle(now.minusSeconds(600), now.minusSeconds(510), null);
        alertOnVehicle(now.minusSeconds(600), now.minusSeconds(510), "");

        assertThat(runner.run()).isEqualTo(3);

        assertThat(gateway.sent()).hasSize(3).extracting(Sent::text).containsOnly(escalationText());
    }

    @Test
    void aFleetNumberOutsideTheSmsAlphabetOrTooLongIsLeftOutAndLoggedWithTheAlertIdOnly(CapturedOutput output)
            throws Exception {
        settings(90, N1);
        Instant now = Instant.now();
        UUID accented = alertOnVehicle(now.minusSeconds(600), now.minusSeconds(510), "N\u00b07");
        UUID tooLong = alertOnVehicle(now.minusSeconds(600), now.minusSeconds(510), "0123456789");

        assertThat(runner.run()).isEqualTo(2);

        assertThat(gateway.sent()).hasSize(2).extracting(Sent::text).containsOnly(escalationText());
        assertThat(outcomes(accented)).containsExactly("SENT");
        assertThat(outcomes(tooLong)).containsExactly("SENT");
        assertThat(output.getAll())
                .contains(accented.toString())
                .contains(tooLong.toString())
                .contains("numéro de flotte inutilisable")
                .doesNotContain("N\u00b07")
                .doesNotContain("0123456789")
                .doesNotContain(N1);
    }

    @Test
    void theRecipientsAreTheNumbersInForceAtSendingTimeNotThoseOfTheCreation() {
        settings(90, N1, N2, N3);
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(600), now.minusSeconds(510));
        // Les numéros changent après la création de l'alerte et avant l'envoi.
        TestDatabase.owner()
                .update("UPDATE fidju.safety_escalation_settings SET escalation_phone_numbers = string_to_array(?, ',')"
                                + " WHERE id = 1",
                        N3);

        runner.run();

        assertThat(gateway.sent()).extracting(Sent::recipient).containsExactly(N3);
        assertThat(escalatedAt(alert)).isNotNull();
    }

    @Test
    void aVeryOverdueAlertIsStillSent() {
        // Après une longue panne du serveur : échéance dépassée de trois jours.
        settings(90, N1);
        Instant now = Instant.now();
        UUID alert = alert(now.minus(Duration.ofDays(3)), now.minus(Duration.ofDays(3)).plusSeconds(90));

        assertThat(runner.run()).isEqualTo(1);

        assertThat(gateway.sent()).extracting(Sent::recipient).containsExactly(N1);
        assertThat(escalatedAt(alert)).isNotNull();
        assertThat(outcomes(alert)).containsExactly("SENT");
    }

    // ---------------------------------------------------------------- rien à envoyer

    @Test
    void anAlertAcknowledgedBeforeTheDeadlineGetsNoSmsAndItsOutcomeIsRecordedOnce() {
        settings(90, N1, N2);
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(600), now.minusSeconds(510));
        TestDatabase.owner()
                .update("UPDATE fidju.alerts SET status = 'ACKNOWLEDGED', acknowledged_at = ?, acknowledged_by_id = ?,"
                                + " acknowledged_by_role = 'OPERATOR' WHERE id = ?",
                        Timestamp.from(now.minusSeconds(560)),
                        UUID.randomUUID(),
                        alert);

        assertThat(runner.run()).isZero();
        assertThat(runner.run()).isZero();

        assertThat(gateway.sent()).isEmpty();
        assertThat(escalatedAt(alert)).isNull();
        assertThat(outcomes(alert)).containsExactly("SKIPPED");
        verify(publisher, never()).publishAfterCommit(eq("/topic/alerts"), eq("ALERT_UPDATED"), any());
    }

    @Test
    void aResolvedAlertGetsNoSms() {
        settings(90, N1);
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(600), now.minusSeconds(510));
        TestDatabase.owner()
                .update("UPDATE fidju.alerts SET status = 'RESOLVED', resolved_at = ? WHERE id = ?",
                        Timestamp.from(now.minusSeconds(520)),
                        alert);

        assertThat(runner.run()).isZero();

        assertThat(gateway.sent()).isEmpty();
        assertThat(outcomes(alert)).containsExactly("SKIPPED");
    }

    @Test
    void anAlertWithoutDeadlineGetsNoSmsEvenWhenSettingsExistNow() {
        // Alerte créée avant la première saisie des paramètres : pas de ligne d'échéance.
        settings(90, N1);
        UUID alert = alert(Instant.now().minusSeconds(3600), null);

        assertThat(runner.run()).isZero();

        assertThat(gateway.sent()).isEmpty();
        assertThat(escalatedAt(alert)).isNull();
        assertThat(outcomes(alert)).isEmpty();
    }

    @Test
    void anAlertNotYetDueGetsNoSmsAndIsLeftToDo() {
        settings(90, N1);
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(30), now.plusSeconds(600));

        assertThat(runner.run()).isZero();

        assertThat(gateway.sent()).isEmpty();
        assertThat(escalatedAt(alert)).isNull();
        assertThat(outcomes(alert)).isEmpty();
    }

    // ---------------------------------------------------------------- un seul envoi

    @Test
    void aSecondPassSendsNothingMore() {
        settings(90, N1, N2);
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(600), now.minusSeconds(510));

        assertThat(runner.run()).isEqualTo(1);
        assertThat(runner.run()).isZero();

        assertThat(gateway.sent()).hasSize(2);
        assertThat(outcomes(alert)).containsExactly("SENT");
        verify(publisher, times(1)).publishAfterCommit(eq("/topic/alerts"), eq("ALERT_UPDATED"), any());
    }

    @Test
    void twoPassesAtTheSameTimeSendOnlyOnce() throws Exception {
        settings(90, N1, N2);
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(600), now.minusSeconds(510));
        // La première passe reste dans la passerelle, sous le verrou de l'alerte, pendant que la seconde passe.
        gateway.blockNextSend();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> first = executor.submit(runner::run);
            assertThat(gateway.awaitBlockedSend(20)).isTrue();

            int second = runner.run();

            gateway.releaseBlockedSend();
            assertThat(second).isZero();
            assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(1);
        } finally {
            gateway.releaseBlockedSend();
            executor.shutdownNow();
        }

        assertThat(gateway.sent()).hasSize(2);
        assertThat(escalatedAt(alert)).isNotNull();
        assertThat(outcomes(alert)).containsExactly("SENT");
        verify(publisher, times(1)).publishAfterCommit(eq("/topic/alerts"), eq("ALERT_UPDATED"), any());
    }

    /**
     * Pendant l'envoi, la ligne de l'alerte est verrouillée pour toute autre transaction : un accusé de réception
     * ({@code UPDATE} conditionnel à {@code OPEN}) attend la fin de l'envoi au lieu de le croiser.
     */
    @Test
    void theAlertRowIsLockedForOtherTransactionsDuringTheSending() throws Exception {
        settings(90, N1);
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(600), now.minusSeconds(510));
        gateway.blockNextSend();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> pass = executor.submit(runner::run);
            assertThat(gateway.awaitBlockedSend(20)).isTrue();

            // Une autre connexion (verrou sans attente, libéré aussitôt) ne peut pas prendre la ligne.
            boolean lockedForOthers = jdbc.queryForList(
                            "SELECT id FROM fidju.alerts WHERE id = ? FOR UPDATE SKIP LOCKED", UUID.class, alert)
                    .isEmpty();

            gateway.releaseBlockedSend();
            assertThat(pass.get(20, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(lockedForOthers).isTrue();
        } finally {
            gateway.releaseBlockedSend();
            executor.shutdownNow();
        }
    }

    // ---------------------------------------------------------------- échec chez le fournisseur

    @Test
    void whenNoSmsLeavesNothingIsMarkedAndTheNextPassTriesAgain() {
        settings(90, N1, N2);
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(600), now.minusSeconds(510));
        gateway.failFor(N1);
        gateway.failFor(N2);

        assertThat(runner.run()).isZero();

        assertThat(gateway.sent()).isEmpty();
        assertThat(escalatedAt(alert)).isNull();
        assertThat(outcomes(alert)).isEmpty();
        verify(publisher, never()).publishAfterCommit(eq("/topic/alerts"), eq("ALERT_UPDATED"), any());

        // L'attente avant la nouvelle tentative (1 minute) est écoulée : même état qu'après un redémarrage du cœur.
        runner.forgetRetries();
        gateway.stopFailing();
        assertThat(runner.run()).isEqualTo(1);

        assertThat(gateway.sent()).extracting(Sent::recipient).containsExactlyInAnyOrder(N1, N2);
        assertThat(escalatedAt(alert)).isNotNull();
        assertThat(outcomes(alert)).containsExactly("SENT");
    }

    @Test
    void whenOnlySomeRecipientsAreReachedTheAlertIsMarkedSentAndTheOthersAreNotRetried() {
        settings(90, N1, N2, N3);
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(600), now.minusSeconds(510));
        gateway.failFor(N2);

        assertThat(runner.run()).isEqualTo(1);
        gateway.stopFailing();
        assertThat(runner.run()).isZero();

        assertThat(gateway.sent()).extracting(Sent::recipient).containsExactlyInAnyOrder(N1, N3);
        assertThat(escalatedAt(alert)).isNotNull();
        assertThat(outcomes(alert)).containsExactly("SENT");
    }

    @Test
    void aNumberRefusedByTheSendPolicyIsAFailureLikeAnyOtherAndNothingIsMarkedIfItIsTheOnlyOne(CapturedOutput output) {
        settings(90, UNLISTED);
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(600), now.minusSeconds(510));

        assertThat(runner.run()).isZero();

        assertThat(gateway.sent()).isEmpty();
        assertThat(escalatedAt(alert)).isNull();
        assertThat(outcomes(alert)).isEmpty();
        assertThat(output.getAll()).doesNotContain(UNLISTED);
    }

    @Test
    void anAlertWaitingForItsRetryIsNotTriedAgainAtTheNextPass() {
        settings(90, N1);
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(600), now.minusSeconds(510));
        gateway.failFor(N1);
        assertThat(runner.run()).isZero();
        gateway.stopFailing();

        // Attente de nouvelle tentative non écoulée : l'alerte est écartée de la sélection, aucun envoi.
        assertThat(runner.run()).isZero();

        assertThat(gateway.sent()).isEmpty();
        assertThat(escalatedAt(alert)).isNull();
    }

    @Test
    void aNewerAlertIsSentEvenWhenTwentyOlderOnesAreFailing() {
        settings(90, N1);
        Instant now = Instant.now();
        for (int i = 0; i < 20; i++) {
            alert(now.minusSeconds(3000 - i), now.minusSeconds(2900 - i));
        }
        UUID newer = alert(now.minusSeconds(600), now.minusSeconds(510));
        gateway.failFor(N1);
        // Le lot est de 20 : la passe ne voit que les 20 plus anciennes, toutes en échec.
        assertThat(runner.run()).isZero();
        gateway.stopFailing();

        // Les 20 sont en attente de nouvelle tentative et exclues : la plus récente est lue et envoyée.
        assertThat(runner.run()).isEqualTo(1);

        assertThat(gateway.sent()).extracting(Sent::recipient).containsExactly(N1);
        assertThat(escalatedAt(newer)).isNotNull();
    }

    /**
     * L'accusé de réception de l'opérateur (mise à jour conditionnelle à {@code OPEN}, comme
     * {@code AlertRepository.acknowledge}) attend la fin de l'envoi, puis aboutit : il n'est ni perdu ni refusé.
     */
    @Test
    void theOperatorAcknowledgementDuringTheSendingWaitsForItThenSucceeds() throws Exception {
        settings(90, N1);
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(600), now.minusSeconds(510));
        gateway.blockNextSend();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> pass = executor.submit(runner::run);
            assertThat(gateway.awaitBlockedSend(20)).isTrue();
            Future<Integer> acknowledgement = executor.submit(() -> jdbc.update(
                    "UPDATE fidju.alerts SET status = 'ACKNOWLEDGED', acknowledged_at = GREATEST(?, created_at),"
                            + " acknowledged_by_id = ?, acknowledged_by_role = 'OPERATOR'"
                            + " WHERE id = ? AND status = 'OPEN'",
                    Timestamp.from(Instant.now()),
                    UUID.randomUUID(),
                    alert));
            Thread.sleep(500);
            // Pendant l'envoi, l'accusé attend le verrou de ligne.
            assertThat(acknowledgement.isDone()).isFalse();

            gateway.releaseBlockedSend();

            assertThat(pass.get(20, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(acknowledgement.get(20, TimeUnit.SECONDS)).isEqualTo(1);
        } finally {
            gateway.releaseBlockedSend();
            executor.shutdownNow();
        }

        assertThat(jdbc.queryForObject("SELECT status FROM fidju.alerts WHERE id = ?", String.class, alert))
                .isEqualTo("ACKNOWLEDGED");
        assertThat(escalatedAt(alert)).isNotNull();
    }

    // ---------------------------------------------------------------- schéma et droits

    @Test
    void theSendingTimeCannotPrecedeTheCreationOfTheAlert() {
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(600), null);

        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE fidju.alerts SET escalated_by_sms_at = ? WHERE id = ?",
                        Timestamp.from(now.minusSeconds(700)),
                        alert))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /** {@code fidju_app} : SELECT et INSERT seuls sur l'issue ; la cascade depuis les alertes reste possible. */
    @Test
    void theAppRoleCanOnlyReadAndInsertTheOutcome() {
        for (String kept : new String[] {"SELECT", "INSERT"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.safety_alert_escalation_outcomes', ?)",
                            Boolean.class,
                            kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.safety_alert_escalation_outcomes', ?)",
                            Boolean.class,
                            revoked))
                    .as(revoked)
                    .isFalse();
        }
    }

    @Test
    void theOutcomeDisappearsWithItsAlert() {
        settings(90, N1);
        Instant now = Instant.now();
        UUID alert = alert(now.minusSeconds(600), now.minusSeconds(510));
        runner.run();
        assertThat(outcomes(alert)).hasSize(1);

        jdbc.update("DELETE FROM fidju.alerts WHERE id = ?", alert);

        assertThat(outcomes(alert)).isEmpty();
    }

    // ---------------------------------------------------------------- outils

    private void settings(int timeoutSeconds, String... numbers) {
        TestDatabase.owner().update("DELETE FROM fidju.safety_escalation_settings");
        TestDatabase.owner()
                .update("INSERT INTO fidju.safety_escalation_settings (id, acknowledgement_timeout_seconds,"
                                + " escalation_phone_numbers, updated_by_user_id, updated_at)"
                                + " VALUES (1, ?, string_to_array(?, ','), ?, now())",
                        timeoutSeconds,
                        String.join(",", numbers),
                        UUID.randomUUID());
    }

    /** Alerte {@code SAFETY} ouverte, avec son échéance si {@code dueAt} est donné. */
    private UUID alert(Instant createdAt, Instant dueAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.alerts (id, type, status, ride_id, created_at, raised_by_id, raised_by_role)"
                        + " VALUES (?, 'SAFETY', 'OPEN', ?, ?, ?, 'PASSENGER')",
                id,
                UUID.randomUUID(),
                Timestamp.from(createdAt),
                UUID.randomUUID());
        if (dueAt != null) {
            jdbc.update(
                    "INSERT INTO fidju.safety_alert_escalations (alert_id, escalation_due_at) VALUES (?, ?)",
                    id,
                    Timestamp.from(dueAt));
        }
        return id;
    }

    /** Alerte {@code SAFETY} ouverte sur un véhicule de numéro de flotte {@code fleetNumber} (peut être nul ou vide). */
    private UUID alertOnVehicle(Instant createdAt, Instant dueAt, String fleetNumber) {
        UUID vehicle = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km, status,"
                        + " created_at) VALUES (?, ?, ?, 'Modele fictif', 3, 0, 'ACTIVE', now())",
                vehicle,
                "ZG-ESC-" + vehicle.toString().substring(0, 8),
                fleetNumber);
        UUID id = alert(createdAt, dueAt);
        jdbc.update("UPDATE fidju.alerts SET vehicle_id = ? WHERE id = ?", vehicle, id);
        return id;
    }

    /** Alerte avec une position de déclenchement (point arbitraire autour du point 0, 0). */
    private UUID alertWithPosition(Instant createdAt, Instant dueAt) {
        UUID id = alert(createdAt, dueAt);
        jdbc.update(
                "UPDATE fidju.alerts SET position = ST_SetSRID(ST_MakePoint(0.5959595959, 0.4848484848), 4326)::geography,"
                        + " position_recorded_at = created_at WHERE id = ?",
                id);
        return id;
    }

    private Instant escalatedAt(UUID alert) {
        Timestamp at = jdbc.queryForObject(
                "SELECT escalated_by_sms_at FROM fidju.alerts WHERE id = ?", Timestamp.class, alert);
        return at == null ? null : at.toInstant();
    }

    private List<String> outcomes(UUID alert) {
        return jdbc.queryForList(
                "SELECT outcome FROM fidju.safety_alert_escalation_outcomes WHERE alert_id = ?", String.class, alert);
    }

    /** Contenu de {@code data} du seul message {@code ALERT_UPDATED} publié sur {@code /topic/alerts}. */
    private JsonNode announcedUpdate() {
        ArgumentCaptor<Object> data = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publishAfterCommit(eq("/topic/alerts"), eq("ALERT_UPDATED"), data.capture());
        return mapper.valueToTree(data.getValue());
    }

    /** Texte du fichier de textes du module Notifications, lu tel quel. */
    private static String escalationText() throws Exception {
        Properties properties = new Properties();
        try (InputStream stream = SafetyEscalationIntegrationTests.class.getResourceAsStream(
                        "/notification/sms-messages.properties");
                InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties.getProperty("safety.escalation");
    }
}
