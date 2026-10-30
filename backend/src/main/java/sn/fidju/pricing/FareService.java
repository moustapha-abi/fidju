package sn.fidju.pricing;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API publique du module Tarification : lecture du tarif unique en vigueur (L1-PRC-01, ADR 0007), pour les modules qui
 * figent le prix d'une course à sa création ({@code ride}, {@code dispatch}). La modification du tarif et son historique
 * restent internes au module (routes d'administration).
 */
@Service
@Transactional(readOnly = true)
public class FareService {

    private final FareRepository fares;

    FareService(FareRepository fares) {
        this.fares = fares;
    }

    /** Version du tarif en vigueur (identifiant et montant), à figer sur une course à sa création. */
    public CurrentFare currentFare() {
        return fares.findCurrent().orElseThrow(FareService::noCurrentFare).toCurrentFare();
    }

    static IllegalStateException noCurrentFare() {
        // La migration V3 crée le tarif initial et une modification remplace la version en vigueur sans la supprimer.
        return new IllegalStateException("Aucun tarif en vigueur.");
    }
}
