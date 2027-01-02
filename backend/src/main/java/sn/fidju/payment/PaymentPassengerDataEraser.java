package sn.fidju.payment;

import java.sql.Types;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.PassengerDataEraser;

/**
 * Effacement à l'échéance des données d'un compte passager tenues par le module Paiement (L1-ACC-03). Les pièces
 * comptables restent.
 *
 * <ul>
 *   <li>{@code payments} : un paiement dont le passager est l'auteur garde sa course, son mode, son statut, ses montants
 *       et ses dates, sans {@code recorded_by_user_id} ; daté par {@code passenger_detached_at}, {@code revision} avancée
 *       d'un cran, sans message sur le sujet de la course. Le rôle {@code PASSENGER} reste. Les paiements saisis par le
 *       chauffeur et ceux sans auteur (paiement Wave en ligne) ne sont pas touchés : ils ne rejoignaient le compte que
 *       par la course, détachée par le module Courses ;
 *   <li>{@code payment_idempotent_requests} : réponses mémorisées du compte supprimées. Celles d'autres appelants ne
 *       sont pas réécrites : aucune ne porte l'identifiant du compte, mais celle de {@code sendRideReceiptSms}
 *       (opérateur, support) garde le numéro masqué du passager ({@code recipientPhoneMasked}) au plus 30 jours, jusqu'à
 *       sa purge ({@link PaymentIdempotentResponsePurge}, ADR 0047) ;
 *   <li>{@code payment_refunds}, {@code payment_refund_journal}, {@code payment_discrepancy_read_traces} et les
 *       paramètres : auteurs du back-office seulement ; {@code payment_receipts},
 *       {@code payment_receipt_sms_dispatches} et {@code payment_wave_webhook_events} : aucun compte.
 * </ul>
 *
 * <p>Les textes libres gardés avec les pièces ne sont pas réécrits. Motif d'écart : ADR 0063, décision 19. Textes des
 * remboursements (motif, détail manuel, commentaire de l'issue, journal) : question 93-8 en attente du product owner
 * titulaire, à lever avant {@code erasure-enabled: true}.
 *
 * <p>Idempotent. Un échec remonte à l'appelant, dont la transaction est annulée. Aucun journal.
 */
@Component
class PaymentPassengerDataEraser implements PassengerDataEraser {

    private static final String DETACH_PAYMENTS = "UPDATE fidju.payments SET recorded_by_user_id = NULL,"
            + " passenger_detached_at = :now, revision = revision + 1"
            + " WHERE recorded_by_user_id = :passengerId AND recorded_by_role = 'PASSENGER'";

    private static final String DELETE_RESPONSES =
            "DELETE FROM fidju.payment_idempotent_requests WHERE caller_id = :passengerId";

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    PaymentPassengerDataEraser(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public OwningModule module() {
        return OwningModule.PAYMENT;
    }

    @Override
    @Transactional
    public void erase(UUID passengerId) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("passengerId", passengerId, Types.OTHER)
                .addValue(
                        "now",
                        clock.instant().truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC),
                        Types.TIMESTAMP_WITH_TIMEZONE);
        jdbc.update(DETACH_PAYMENTS, parameters);
        jdbc.update(DELETE_RESPONSES, parameters);
    }
}
