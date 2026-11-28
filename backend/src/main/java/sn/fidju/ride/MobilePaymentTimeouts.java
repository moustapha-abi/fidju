package sn.fidju.ride;

import java.util.OptionalInt;

/**
 * SPI du module Courses, implémentée par le module {@code payment} : le délai d'attente du paiement mobile en vigueur
 * ({@code PaymentSettings.mobilePaymentTimeoutSeconds}, L1-PAY-02, ADR 0009 et 0061).
 *
 * <p>Le module {@code payment} dépend déjà du module {@code ride} (API publique) ; le sens inverse est interdit. Comme
 * les SPI du module {@code driver} ({@code ShiftCollections}, {@code DriverRideActivity}), l'interface est donc posée
 * dans le module qui a besoin de la valeur, et le module qui la détient l'implémente : {@code ride} ne cite aucune
 * classe de {@code payment}, et aucun cycle n'apparaît.
 *
 * <p>Le module Courses l'appelle à la fin d'une course ({@code completeRide}), dans la transaction de la transition, et
 * en tire l'échéance du paiement mobile ({@code RideRules.mobilePaymentDeadline}). Aucune valeur par défaut : tant
 * qu'aucune saisie n'a réussi, la réponse est vide.
 */
public interface MobilePaymentTimeouts {

    /**
     * Délai d'attente du paiement mobile en vigueur à cet instant, en secondes (au moins 1).
     *
     * @return le délai, ou vide s'il n'a jamais été saisi
     */
    OptionalInt currentSeconds();
}
