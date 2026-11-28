package sn.fidju.payment;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;

/**
 * Corps {@code CashPaymentCreate} du contrat, tel que reçu, avant contrôle par {@link PaymentRules#cashPayment}.
 *
 * <p>Le montant est lu comme un nœud JSON pour être contrôlé tel qu'il est écrit : un entier JSON seulement, jamais un
 * texte ({@code "500"}) converti ni un décimal arrondi. Le motif d'écart est un texte libre : {@link #toString()} ne le
 * montre pas.
 *
 * @param rideId course encaissée
 * @param amountXof montant encaissé, en francs CFA entiers
 * @param discrepancyReason motif d'écart, obligatoire si le montant diffère du montant dû
 * @param occurredAt heure du geste sur la tablette, si l'encaissement a été mis en file
 */
record CashPaymentRequest(UUID rideId, JsonNode amountXof, String discrepancyReason, Instant occurredAt) {

    @Override
    public String toString() {
        return "CashPaymentRequest[rideId=" + rideId + ", motif masqué, occurredAt=" + occurredAt + "]";
    }
}
