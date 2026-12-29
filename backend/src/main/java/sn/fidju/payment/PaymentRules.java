package sn.fidju.payment;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import sn.fidju.driver.ShiftCollections;
import sn.fidju.ride.RideStatus;

/**
 * Règles de l'encaissement en espèces ({@code recordCashPayment}), reprises du contrat ({@code CashPaymentCreate}) et de
 * l'ADR 0009, et encaissements en espèces d'un service (ADR 0012). Aucune règle de montant n'est ajoutée au contrat : ni
 * plafond, ni refus d'un trop-perçu (question ouverte de L1-PAY-01) ; tout écart avec le montant dû est accepté avec un
 * motif.
 */
final class PaymentRules {

    static final String AMOUNT_FIELD = "amountXof";
    static final String REASON_FIELD = "discrepancyReason";
    static final String OCCURRED_AT_FIELD = "occurredAt";

    /** {@code CashPaymentCreate.discrepancyReason} : de 1 à 500 caractères. */
    static final int DISCREPANCY_REASON_MAX_LENGTH = 500;

    private PaymentRules() {}

    /**
     * Corps {@code CashPaymentCreate} contrôlé : {@code rideId} obligatoire ; {@code amountXof} obligatoire, entier JSON
     * qui tient dans un {@code long}, au moins 0 (un décimal, même {@code 500.0}, un texte, un booléen ou {@code null}
     * sont refusés) ; {@code discrepancyReason} facultatif, de 1 à 500 caractères, sans caractère de contrôle autre
     * que la tabulation et les fins de ligne (même règle que le motif d'annulation d'une course) ;
     * {@code occurredAt} facultatif, contrôlé dans son seul format à la lecture du corps, tronqué à la milliseconde.
     * Les messages ne recopient jamais la valeur reçue.
     *
     * @throws PaymentException {@code 400 VALIDATION_ERROR} sur le premier champ en cause
     */
    static CashPaymentOrder cashPayment(CashPaymentRequest body) {
        if (body == null) {
            throw PaymentException.invalid(null, "Corps de requête absent : un objet JSON est attendu.");
        }
        if (body.rideId() == null) {
            throw PaymentException.invalid("rideId", "La course est obligatoire.");
        }
        long amount = amountXof(body.amountXof());
        String reason = body.discrepancyReason();
        if (reason != null) {
            if (reason.isEmpty()) {
                throw PaymentException.invalid(REASON_FIELD, "Le motif d'écart, s'il est donné, ne peut pas être vide.");
            }
            if (reason.codePointCount(0, reason.length()) > DISCREPANCY_REASON_MAX_LENGTH) {
                throw PaymentException.invalid(
                        REASON_FIELD,
                        "Le motif d'écart ne doit pas dépasser " + DISCREPANCY_REASON_MAX_LENGTH + " caractères.");
            }
            if (hasForbiddenControl(reason)) {
                throw PaymentException.invalid(
                        REASON_FIELD, "Le motif d'écart contient un caractère de contrôle non autorisé.");
            }
        }
        return new CashPaymentOrder(body.rideId(), amount, reason, truncated(body.occurredAt()));
    }

    /**
     * Corps {@code WaveQrPaymentDeclaration} contrôlé : {@code amountXof} obligatoire, entier JSON qui tient dans un
     * {@code long}, au moins 0 (même règle que l'encaissement : ni décimal, ni texte, ni booléen, ni {@code null}) ;
     * {@code occurredAt} obligatoire, contrôlé dans son seul format à la lecture du corps (date-time avec fuseau), tronqué
     * à la milliseconde : sa valeur ne provoque jamais de refus et ne remplace pas l'heure de réception (ADR 0015,
     * point 6). Aucun autre champ n'est lu : ni compte Wave du passager, ni référence de transaction.
     *
     * @throws PaymentException {@code 400 VALIDATION_ERROR} sur le premier champ en cause
     */
    static WaveQrPaymentOrder waveQrDeclaration(UUID rideId, UUID idempotencyKey, WaveQrPaymentRequest body) {
        if (body == null) {
            throw PaymentException.invalid(null, "Corps de requête absent : un objet JSON est attendu.");
        }
        long amount = amountXof(body.amountXof());
        if (body.occurredAt() == null) {
            throw PaymentException.invalid(
                    OCCURRED_AT_FIELD, "L'heure de la déclaration sur la tablette est obligatoire.");
        }
        return new WaveQrPaymentOrder(rideId, amount, truncated(body.occurredAt()), idempotencyKey);
    }

    /**
     * Vrai si le montant déclaré par le QR fixe diffère du montant dû de la course : {@code 422
     * PAYMENT_AMOUNT_MISMATCH}, plus faible comme plus fort (ADR 0082, décision 3, réponse A).
     */
    static boolean amountMismatch(long declaredXof, long amountDueXof) {
        return declaredXof != amountDueXof;
    }

    /**
     * Corps {@code MobileMoneyPaymentCreate} contrôlé : {@code rideId} et {@code provider} ({@code WAVE} ou
     * {@code ORANGE_MONEY}) obligatoires.
     *
     * @throws PaymentException {@code 400 VALIDATION_ERROR} sur le premier champ en cause
     */
    static MobileMoneyPaymentOrder mobileMoneyPayment(MobileMoneyPaymentRequest body) {
        if (body == null) {
            throw PaymentException.invalid(null, "Corps de requête absent : un objet JSON est attendu.");
        }
        if (body.rideId() == null) {
            throw PaymentException.invalid("rideId", "La course est obligatoire.");
        }
        if (PaymentMethod.WAVE.name().equals(body.provider())) {
            return new MobileMoneyPaymentOrder(body.rideId(), PaymentMethod.WAVE);
        }
        if (PaymentMethod.ORANGE_MONEY.name().equals(body.provider())) {
            return new MobileMoneyPaymentOrder(body.rideId(), PaymentMethod.ORANGE_MONEY);
        }
        throw PaymentException.invalid("provider", "Le moyen de paiement vaut WAVE ou ORANGE_MONEY.");
    }

    /** Forme canonique d'une demande de paiement mobile, pour l'idempotence. */
    static String fingerprint(MobileMoneyPaymentOrder order) {
        return "rideId=" + order.rideId() + "|provider=" + order.provider();
    }

    /**
     * Expiration enregistrée d'une session de paiement en ligne (ADR 0096, question 125) : celle que donne le
     * fournisseur, sinon l'heure du serveur à la création plus la durée par défaut.
     */
    static Instant sessionExpiry(Instant fromProvider, Instant createdAt, Duration defaultTtl) {
        return fromProvider != null ? fromProvider : createdAt.plus(defaultTtl);
    }

    /**
     * Vrai dès l'heure d'expiration de la session du fournisseur. Tout paiement en ligne {@code PENDING} en a une
     * ({@code payments_online_pending_expiry_ck}, V63) ; sans expiration (autre canal), rien n'expire.
     */
    static boolean isSessionExpired(Instant expiresAt, Instant now) {
        return expiresAt != null && !now.isBefore(expiresAt);
    }

    /**
     * Forme canonique d'une déclaration contrôlée, pour l'idempotence : la course, le montant et l'heure de la
     * déclaration. La clé d'idempotence n'en fait pas partie. Seule son empreinte SHA-256 est conservée.
     */
    static String fingerprint(WaveQrPaymentOrder order) {
        return new StringBuilder()
                .append("rideId=").append(order.rideId())
                .append("|amountXof=").append(order.amountXof())
                .append("|occurredAt=").append(order.occurredAt())
                .toString();
    }

    /**
     * Montant encaissé lu tel qu'il est écrit dans le corps JSON.
     *
     * @throws PaymentException {@code 400 VALIDATION_ERROR} sur {@code amountXof}
     */
    static long amountXof(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            throw PaymentException.invalid(AMOUNT_FIELD, "Le montant encaissé est obligatoire.");
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) {
            throw PaymentException.invalid(
                    AMOUNT_FIELD, "Le montant encaissé doit être un nombre entier de francs CFA, au moins 0.");
        }
        return value.longValue();
    }

    /**
     * Vrai si le montant encaissé diffère du montant dû et qu'aucun motif n'est donné :
     * {@code 422 CASH_DISCREPANCY_REASON_REQUIRED}. Un écart en dessous comme au-dessus du montant dû est accepté avec un
     * motif (contrat ; le trop-perçu reste une question ouverte de L1-PAY-01, non tranchée ici).
     */
    static boolean discrepancyReasonMissing(long amountXof, long amountDueXof, String discrepancyReason) {
        return amountXof != amountDueXof && discrepancyReason == null;
    }

    /** Vrai si une course au statut donné peut être encaissée : {@code TERMINEE} seulement (ADR 0009). */
    static boolean isPayable(RideStatus status) {
        return status == RideStatus.TERMINEE;
    }

    /**
     * Forme canonique d'un encaissement contrôlé, pour l'idempotence : la course, le montant, le motif et l'heure du
     * geste. Seule son empreinte SHA-256 est conservée, jamais cette forme.
     */
    static String fingerprint(CashPaymentOrder order) {
        return new StringBuilder()
                .append("rideId=").append(order.rideId())
                .append("|amountXof=").append(order.amountXof())
                .append("|discrepancyReason=").append(sized(order.discrepancyReason()))
                .append("|occurredAt=").append(order.occurredAt() == null ? "-" : order.occurredAt())
                .toString();
    }

    /**
     * Encaissements en espèces d'un service (ADR 0012, L1-DRV-02) : parmi les paiements des courses du service, ceux en
     * espèces réussis ({@code CASH}, {@code SUCCEEDED}). Une course terminée et non payée n'a aucun paiement réussi, et
     * un paiement mobile n'est pas en espèces : ni l'une ni l'autre n'entre dans le montant attendu. Chaque course compte
     * pour son montant dû ({@code amountDueXof} : prix annoncé moins la réduction) ; le montant déclaré est la somme des
     * montants encaissés confirmés par le chauffeur. L'index unique {@code payments_cash_succeeded_uq} (V21) garantit au
     * plus un encaissement en espèces réussi par course.
     *
     * @throws ArithmeticException si une somme dépasse un {@code long} (jamais d'arrondi ni de troncature)
     */
    static ShiftCollections.CashCollection cashCollection(List<ShiftPaymentLine> payments) {
        int count = 0;
        long expected = 0L;
        long declared = 0L;
        for (ShiftPaymentLine payment : payments) {
            if (payment.method() == PaymentMethod.CASH && payment.status() == PaymentStatus.SUCCEEDED) {
                count = Math.addExact(count, 1);
                expected = Math.addExact(expected, payment.amountDueXof());
                declared = Math.addExact(declared, payment.amountXof());
            }
        }
        return new ShiftCollections.CashCollection(count, expected, declared);
    }

    /**
     * Paiements mobiles réussis d'un service ({@code ShiftSummary.mobileMoneyCollectedXof}) : parmi les paiements des
     * courses du service, somme des montants des paiements réussis ({@code SUCCEEDED}) d'un moyen autre que
     * {@code CASH}. Un paiement en attente, échoué, annulé ou expiré n'y entre pas.
     *
     * @throws ArithmeticException si la somme dépasse un {@code long} (jamais d'arrondi ni de troncature)
     */
    static long mobileMoneyCollected(List<ShiftPaymentLine> payments) {
        long total = 0L;
        for (ShiftPaymentLine payment : payments) {
            if (payment.method() != PaymentMethod.CASH && payment.status() == PaymentStatus.SUCCEEDED) {
                total = Math.addExact(total, payment.amountXof());
            }
        }
        return total;
    }

    /** Taille de page par défaut et maximale (paramètre {@code Limit} du contrat). */
    static final int PAGE_LIMIT_DEFAULT = 20;

    static final int PAGE_LIMIT_MAX = 100;

    /**
     * Taille de page demandée ({@code limit}), {@value #PAGE_LIMIT_DEFAULT} si elle est absente.
     *
     * @throws PaymentException {@code 400 VALIDATION_ERROR} sur {@code limit} hors de 1 à {@value #PAGE_LIMIT_MAX}
     */
    static int pageLimit(Integer value) {
        if (value == null) {
            return PAGE_LIMIT_DEFAULT;
        }
        if (value < 1 || value > PAGE_LIMIT_MAX) {
            throw PaymentException.invalid(
                    "limit", "La taille de page doit être comprise entre 1 et " + PAGE_LIMIT_MAX + ".");
        }
        return value;
    }

    /**
     * Filtre {@code overdue} de {@code listUnpaidRides} (booléen du contrat) : {@code true} ou {@code false} ;
     * {@code null} s'il est absent ou vide (« overdue= » n'est pas un filtre). Les autres écritures acceptées par
     * Spring ({@code yes}, {@code 1}, {@code on}…) sont refusées.
     *
     * @throws PaymentException {@code 400 VALIDATION_ERROR} sur {@code overdue}
     */
    static Boolean overdueFilter(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        return switch (value) {
            case "true" -> Boolean.TRUE;
            case "false" -> Boolean.FALSE;
            default -> throw PaymentException.invalid("overdue", "Le paramètre overdue vaut true ou false.");
        };
    }

    /**
     * Délai d'attente du paiement dépassé ({@code UnpaidRide.overdue}) pour une course non payée : son échéance de
     * paiement mobile ({@code Ride.mobilePaymentDeadlineAt}) est atteinte, ou, prévue en espèces, elle n'a pas été
     * encaissée à la fermeture de son service (service fermé). Aucun délai n'est supposé : une course en paiement
     * mobile sans échéance n'est pas en retard, même si son service est fermé.
     *
     * @param plannedMethod mode de paiement prévu de la course
     * @param mobilePaymentDeadlineAt échéance du paiement mobile, ou {@code null}
     * @param shiftClosed vrai si le service de la course est fermé
     */
    static boolean isOverdue(
            PaymentMethod plannedMethod, Instant mobilePaymentDeadlineAt, boolean shiftClosed, Instant now) {
        if (mobilePaymentDeadlineAt != null && !now.isBefore(mobilePaymentDeadlineAt)) {
            return true;
        }
        return plannedMethod == PaymentMethod.CASH && shiftClosed;
    }

    /**
     * Course dont le paiement Wave est en attente, pour le refus de fermeture du service
     * ({@code closeShift}, {@code 409 WAVE_PAYMENT_PENDING}, ADR 0061, décision 6, questions 45 et 58) : l'appelant ne
     * donne ici que des courses {@code TERMINEE} au mode prévu {@code WAVE}, sans paiement réussi. Reste à vérifier :
     *
     * <ul>
     *   <li>l'échéance existe et n'est pas écoulée (heure du serveur antérieure à l'échéance) ; sans échéance, pas
     *       d'attente (question 58, réponse A du 10 décembre 2026) ;
     *   <li>le dernier paiement mobile n'existe pas (l'attente court dès la fin de la course) ou est un paiement
     *       {@code WAVE} {@code PENDING} ; {@code FAILED}, {@code CANCELLED} et {@code EXPIRED} ne sont plus en attente,
     *       et un dernier paiement {@code ORANGE_MONEY} ne bloque pas (contrat 3.8.1).
     * </ul>
     *
     * @param lastMobileMethod moyen du dernier paiement mobile de la course, {@code null} s'il n'y en a aucun
     * @param lastMobileStatus statut du dernier paiement mobile, {@code null} s'il n'y en a aucun
     */
    static boolean isWavePaymentPending(
            Instant mobilePaymentDeadlineAt,
            Instant now,
            PaymentMethod lastMobileMethod,
            PaymentStatus lastMobileStatus) {
        if (mobilePaymentDeadlineAt == null || !now.isBefore(mobilePaymentDeadlineAt)) {
            return false;
        }
        if (lastMobileMethod == null) {
            return true;
        }
        return lastMobileMethod == PaymentMethod.WAVE && lastMobileStatus == PaymentStatus.PENDING;
    }

    /**
     * Course dont le mode prévu n'est pas {@code WAVE} et qui a un paiement Wave en attente, pour le même refus
     * (contrat 3.34.0, question 123, option C) : l'appelant ne donne que des courses {@code TERMINEE} sans paiement
     * réussi. Son dernier paiement mobile est un Wave en ligne {@code PENDING} dont la session n'est pas expirée (toute
     * session en ligne a une expiration, question 125). Aucun délai d'attente ne compte : sans paiement mobile, la course
     * ne bloque pas.
     *
     * @param method moyen du dernier paiement mobile de la course, {@code null} s'il n'y en a aucun
     * @param channel canal de ce paiement, {@code null} s'il n'y en a aucun
     * @param status statut de ce paiement, {@code null} s'il n'y en a aucun
     * @param expiresAt expiration de sa session, {@code null} sans paiement en ligne
     */
    static boolean isOnlineWavePaymentPending(
            PaymentMethod method, PaymentChannel channel, PaymentStatus status, Instant expiresAt, Instant now) {
        return method == PaymentMethod.WAVE
                && channel == PaymentChannel.ONLINE_CHECKOUT
                && status == PaymentStatus.PENDING
                && !isSessionExpired(expiresAt, now);
    }

    static Instant truncated(Instant value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.MILLIS);
    }

    /** Caractère de contrôle autre que la tabulation, le saut de ligne et le retour chariot. */
    static boolean hasForbiddenControl(String text) {
        return text.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\t' && c != '\n' && c != '\r');
    }

    /** Texte précédé de sa longueur, pour qu'aucun texte ne puisse imiter un autre champ ; {@code -} pour absent. */
    private static String sized(String text) {
        return text == null ? "-" : text.length() + ":" + text;
    }
}
