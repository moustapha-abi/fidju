package sn.fidju.pricing;

import java.util.Objects;
import java.util.UUID;

/**
 * Version du tarif en vigueur, lue par les autres modules (une course garde l'identifiant et le montant annoncés à sa
 * création, ADR 0007).
 *
 * @param id identifiant de la version du tarif ({@code Fare.id} du contrat)
 * @param priceXof prix d'une course en francs CFA entiers, au moins 1
 */
public record CurrentFare(UUID id, long priceXof) {

    public CurrentFare {
        Objects.requireNonNull(id, "id");
        if (priceXof < 1) {
            throw new IllegalArgumentException("Le prix d'une course est d'au moins 1 XOF.");
        }
    }
}
