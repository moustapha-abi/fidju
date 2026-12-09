package sn.fidju.payment;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;

/**
 * Corps {@code WaveQrPaymentDeclaration} du contrat, tel que reçu, avant contrôle par
 * {@link PaymentRules#waveQrDeclaration}. Le montant est lu comme un nœud JSON pour être contrôlé tel qu'il est écrit
 * (un entier JSON seulement). Aucune donnée du compte Wave du passager ni référence de transaction.
 *
 * @param amountXof montant payé par Wave déclaré, en francs CFA entiers
 * @param occurredAt heure de la déclaration sur la tablette
 */
record WaveQrPaymentRequest(JsonNode amountXof, Instant occurredAt) {}
