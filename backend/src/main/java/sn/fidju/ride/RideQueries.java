package sn.fidju.ride;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PhoneNumber;

/**
 * Lecture des courses par les autres modules ({@code docs/conception/evenements-modules.md}, section 3.6 :
 * {@code RideQueries}). Pour l'instant, les courses {@code TERMINEE} sans paiement réussi, dont le module
 * {@code payment} a besoin pour la liste « Courses non payées » ({@code listUnpaidRides}, L1-PAY-02, ADR 0009), rendues
 * dans la vue {@code Ride} du back-office pour tous les rôles de la route, et le statut et les personnes d'une course
 * ({@link #findParties}), que le module {@code safety} lit pour déclencher une alerte (L1-SAF-01), et les données
 * du reçu ({@link #findReceiptRide}, L1-PAY-04). Les autres lectures prévues (contact du client) viendront avec les
 * stories qui les utilisent.
 */
public interface RideQueries {

    /** Modes de paiement prévus ({@code PaymentMethod} du contrat), valeurs de {@link UnpaidRideCriteria}. */
    Set<String> PAYMENT_METHODS = Set.of("CASH", "WAVE", "ORANGE_MONEY");

    /**
     * Courses {@code TERMINEE} sans paiement réussi (même définition que {@code ShiftSummary.unpaidRideCount},
     * {@link sn.fidju.driver.ShiftRideStatistics}), qui répondent aux critères, triées par heure de fin de course
     * croissante puis par identifiant croissant, strictement après {@code after} s'il est donné. Une course
     * {@code PAYEE} n'y figure jamais. Lu dans la transaction de l'appelant s'il y en a une.
     *
     * @param after position de la dernière course déjà lue, ou {@code null} pour commencer au début
     * @param limit nombre maximal de courses lues, au moins 1
     */
    List<UnpaidRide> findUnpaidRides(UnpaidRideCriteria criteria, UnpaidRidePosition after, int limit);

    /**
     * Ce qu'il faut pour chercher un chauffeur à une course : son statut et son point de départ, pour le module
     * {@code dispatch} (attribution automatique, L1-DSP-01). Course inconnue : vide. Lu dans la transaction de
     * l'appelant s'il y en a une, sans verrou.
     */
    Optional<RideSearch> findSearch(UUID rideId);

    /**
     * Ce qu'une proposition de course montre au chauffeur ({@code DispatchOffer} du contrat) : statut, départ, arrivée,
     * prix annoncé, montant dû et mode de paiement, pour le module {@code dispatch} (L1-DSP-01, partie 4b). Course
     * inconnue : vide. Lu dans la transaction de l'appelant s'il y en a une, sans verrou. Ni le nom ni le numéro du
     * client n'y figurent.
     */
    Optional<OfferedRide> findOffered(UUID rideId);

    /**
     * La course telle que {@code getRide} la sert au chauffeur qui l'a acceptée, sur le véhicule de sa tablette, pour le
     * rejeu d'une acceptation ({@code acceptDispatchOffer}, L1-DSP-01, partie 4b) : numéro du client retiré dès que la
     * course n'est plus {@code ACCEPTEE} ni {@code SUR_PLACE} (ADR 0019). Vide si la course est inconnue, attribuée à un
     * autre chauffeur ou rattachée à un autre véhicule. Lu dans la transaction de l'appelant s'il y en a une, sans
     * verrou. La vue porte des positions et un numéro : jamais dans un journal.
     */
    Optional<JsonNode> findForDriver(UUID rideId, UUID driverId, UUID vehicleId);

    /**
     * Statut et personnes d'une course, pour le module {@code safety} ({@code triggerSafetyAlert}, L1-SAF-01 : course
     * active, passager et chauffeur attribué, véhicule). Course inconnue : vide. Lu dans la transaction de l'appelant
     * s'il y en a une, sans verrou.
     *
     * <p>{@link RideParties#passengerId()} est le compte du passager qui a commandé la course depuis l'app
     * ({@code createPassengerRide}, L1-RID-01) ; {@code null} pour une course hélée ou saisie par l'opérateur.
     */
    Optional<RideParties> findParties(UUID rideId);

    /**
     * Numéro du client d'une course d'origine {@code OPERATEUR}, saisi par l'opérateur, pour le module
     * {@code notification} (SMS des étapes Acceptée et Sur place, L1-RID-02 et L1-NOT-01). Vide si la course est
     * inconnue, d'une autre origine, sans numéro ou anonymisée. Donnée personnelle : le numéro ne passe jamais par
     * l'événement {@link RideStatusChanged}, et l'appelant ne le journalise pas ({@link PhoneNumber#toString()} le
     * masque). Lu dans la transaction de l'appelant s'il y en a une, sans verrou.
     */
    Optional<PhoneNumber> findOperatorCustomerPhone(UUID rideId);

    /**
     * Ce qu'il faut d'une course pour son reçu ({@code getRideReceipt}, L1-PAY-04), pour le module {@code payment}.
     * Course inconnue : vide. La course est rendue quel que soit son statut : l'appelant contrôle d'abord le périmètre,
     * puis le statut. Lu dans la transaction de l'appelant s'il y en a une, sans verrou. Ni nom, ni numéro, ni point.
     */
    Optional<ReceiptRide> findReceiptRide(UUID rideId);

    /**
     * Seul destinataire possible du reçu par SMS d'une course ({@code sendRideReceiptSms}, L1-PAY-04) : le numéro saisi
     * par l'opérateur pour une course d'origine {@code OPERATEUR} ; le numéro du compte actif du passager pour une course
     * d'origine {@code APP}. Vide si la course est inconnue, hélée, sans numéro, anonymisée ou si le compte est
     * désactivé ou inconnu. Donnée personnelle : jamais dans un événement ni un journal.
     */
    Optional<PhoneNumber> findReceiptRecipient(UUID rideId);

    /**
     * Données d'une course utiles à son reçu. Les libellés sont des données de position : le {@code toString} ne les
     * montre pas.
     *
     * @param passengerId compte du passager, {@code null} pour une course hélée ou saisie par l'opérateur
     * @param startedAt passage à {@code EN_COURSE}, ou {@code null}
     * @param completedAt passage à {@code TERMINEE}, ou {@code null}
     * @param pickupLabel libellé du départ, {@code null} sans libellé ou pour une course anonymisée
     * @param dropoffLabel libellé de l'arrivée, {@code null} sans libellé ou pour une course anonymisée
     * @param paymentMethod mode de paiement prévu à la commande ({@code CASH}, {@code WAVE} ou {@code ORANGE_MONEY})
     * @param settlement passage à {@code PAYEE}, {@code null} pour une course qui n'est pas {@code PAYEE}
     */
    record ReceiptRide(
            UUID rideId,
            RideStatus status,
            UUID passengerId,
            Instant startedAt,
            Instant completedAt,
            String pickupLabel,
            String dropoffLabel,
            long announcedPriceXof,
            long discountXof,
            String paymentMethod,
            Settlement settlement) {

        public ReceiptRide {
            Objects.requireNonNull(rideId, "rideId");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(paymentMethod, "paymentMethod");
        }

        @Override
        public String toString() {
            return "ReceiptRide[rideId=" + rideId + ", status=" + status + ", lieux masqués]";
        }
    }

    /**
     * Passage d'une course à {@code PAYEE}.
     *
     * @param paymentId paiement qui a réglé la course, {@code null} pour un montant dû nul (aucun paiement)
     * @param amountPaidXof montant payé ({@code Ride.finalPriceXof})
     * @param paidAt heure de réception du paiement par le serveur
     */
    record Settlement(UUID paymentId, long amountPaidXof, Instant paidAt) {

        public Settlement {
            Objects.requireNonNull(paidAt, "paidAt");
        }
    }

    /**
     * Statut et départ d'une course, pour la recherche d'un chauffeur. Le départ est une position : le
     * {@code toString} ne le montre pas, et aucun appelant ne le journalise.
     *
     * @param pickup point de départ de la course
     */
    record RideSearch(UUID rideId, RideStatus status, GeoPoint pickup) {

        public RideSearch {
            Objects.requireNonNull(rideId, "rideId");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(pickup, "pickup");
        }

        @Override
        public String toString() {
            return "RideSearch[rideId=" + rideId + ", status=" + status + ", départ masqué]";
        }
    }

    /**
     * Statut et personnes d'une course. Identifiants seulement : ni nom, ni numéro, ni position.
     *
     * @param status statut courant
     * @param passengerId compte du passager, {@code null} pour une course sans compte passager (course hélée, course
     *     saisie par l'opérateur)
     * @param driverId chauffeur attribué, {@code null} avant l'attribution
     * @param vehicleId véhicule de la course, {@code null} avant l'attribution
     * @param shiftId service de la course, {@code null} avant l'attribution
     */
    record RideParties(
            UUID rideId, RideStatus status, UUID passengerId, UUID driverId, UUID vehicleId, UUID shiftId) {

        public RideParties {
            Objects.requireNonNull(rideId, "rideId");
            Objects.requireNonNull(status, "status");
        }
    }

    /**
     * Critères, chacun facultatif. {@code from} inclus et {@code to} exclu portent sur l'heure de fin de course (UTC),
     * clé du tri de la liste.
     *
     * @param paymentMethod mode de paiement prévu à la commande, l'une des valeurs de {@link #PAYMENT_METHODS}
     */
    record UnpaidRideCriteria(UUID driverId, UUID shiftId, String paymentMethod, Instant from, Instant to) {

        public UnpaidRideCriteria {
            if (paymentMethod != null && !PAYMENT_METHODS.contains(paymentMethod)) {
                throw new IllegalArgumentException("Mode de paiement inconnu.");
            }
        }

        /** Aucun critère. */
        public static UnpaidRideCriteria none() {
            return new UnpaidRideCriteria(null, null, null, null, null);
        }
    }

    /** Position d'une course dans la liste : heure de fin de course et identifiant. */
    record UnpaidRidePosition(Instant endedAt, UUID rideId) {

        public UnpaidRidePosition {
            Objects.requireNonNull(endedAt, "endedAt");
            Objects.requireNonNull(rideId, "rideId");
        }
    }

    /**
     * Course non payée.
     *
     * @param paymentMethod mode de paiement prévu ({@code Ride.paymentMethod})
     * @param shiftId service de la course ({@code Ride.shiftId})
     * @param endedAt heure de fin de course ({@code Ride.completedAt}), clé du tri ; l'heure de création si la course
     *     n'a pas d'événement vers {@code TERMINEE} dans son journal (cas qui ne se produit pas : chaque transition est
     *     journalisée)
     * @param mobilePaymentDeadlineAt échéance du paiement mobile ({@code Ride.mobilePaymentDeadlineAt}), posée à
     *     la fin de course d'une course en mode mobile à montant dû non nul quand un délai d'attente était saisi
     *     (L1-PAY-02, partie 4, {@link RideRules#mobilePaymentDeadline}) ; {@code null} sinon (espèces, aucun délai
     *     saisi à la fin de la course : ADR 0009 et 0061)
     * @param ride vue {@code Ride} du contrat, la même pour tous les rôles de {@code listUnpaidRides} : celle que
     *     {@code getRide} sert au back-office ({@code OPERATOR}, {@code FLEET_MANAGER}, {@code SUPPORT}), numéro du
     *     client compris, y compris pour {@code ADMIN} (décision du product owner titulaire du 12 novembre 2026)
     */
    record UnpaidRide(
            UUID rideId,
            String paymentMethod,
            UUID shiftId,
            Instant endedAt,
            Instant mobilePaymentDeadlineAt,
            JsonNode ride) {

        public UnpaidRide {
            Objects.requireNonNull(rideId, "rideId");
            Objects.requireNonNull(paymentMethod, "paymentMethod");
            Objects.requireNonNull(endedAt, "endedAt");
            Objects.requireNonNull(ride, "ride");
        }

        /** Position de cette course dans la liste. */
        public UnpaidRidePosition position() {
            return new UnpaidRidePosition(endedAt, rideId);
        }

        @Override
        public String toString() {
            return "UnpaidRide[rideId=" + rideId + ", paymentMethod=" + paymentMethod + ", shiftId=" + shiftId
                    + ", endedAt=" + endedAt + ", vue masquée]";
        }
    }

    /**
     * Lieu de départ ou d'arrivée d'une course proposée (schéma {@code Place}). Donnée de position : le
     * {@code toString} ne montre ni le point ni le libellé.
     *
     * @param label libellé lisible, ou {@code null}
     * @param landmarkId repère choisi, ou {@code null}
     */
    record OfferedPlace(GeoPoint point, String label, UUID landmarkId) {

        public OfferedPlace {
            Objects.requireNonNull(point, "point");
        }

        @Override
        public String toString() {
            return "OfferedPlace[coordonnées et libellé masqués]";
        }
    }

    /**
     * Course telle que la proposition la montre au chauffeur.
     *
     * @param dropoff arrivée, ou {@code null} tant qu'elle n'est pas saisie
     * @param paymentMethod mode de paiement prévu ({@code CASH}, {@code WAVE} ou {@code ORANGE_MONEY})
     */
    record OfferedRide(
            UUID rideId,
            RideStatus status,
            OfferedPlace pickup,
            OfferedPlace dropoff,
            long announcedPriceXof,
            long amountDueXof,
            String paymentMethod) {

        public OfferedRide {
            Objects.requireNonNull(rideId, "rideId");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(pickup, "pickup");
            Objects.requireNonNull(paymentMethod, "paymentMethod");
        }

        @Override
        public String toString() {
            return "OfferedRide[rideId=" + rideId + ", status=" + status + ", lieux masqués]";
        }
    }
}
