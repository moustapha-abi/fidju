package sn.fidju.pricing;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes du tarif (tag {@code pricing} du contrat) : {@code getCurrentFare}, {@code updateFare} et
 * {@code listFareHistory}. Les rôles reprennent l'extension {@code x-roles} de chaque opération. Les erreurs sont
 * rendues par {@link PricingProblemHandler}.
 *
 * <p>L'en-tête {@code Idempotency-Key}, facultatif sur {@code updateFare}, est lu et contrôlé (UUID) mais pas encore
 * mémorisé, comme dans le module Flotte : voir {@code backend/README.md}, « Module Tarification ».
 */
@RestController
class FareController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** {@code x-roles} de {@code getCurrentFare} : tous les rôles du contrat sauf {@code TABLET}. */
    static final String READ_ROLES =
            "hasAnyRole('PASSENGER', 'DRIVER', 'OPERATOR', 'FLEET_MANAGER', 'SUPPORT', 'ADMIN')";

    /** {@code x-roles} de {@code updateFare} et {@code listFareHistory}. */
    static final String ADMIN_ROLE = "hasRole('ADMIN')";

    private final FareAdministration fares;

    FareController(FareAdministration fares) {
        this.fares = fares;
    }

    /** {@code getCurrentFare} : schéma {@code Fare}. */
    @GetMapping("/api/v1/pricing/fare")
    @PreAuthorize(READ_ROLES)
    public FareRecord.Fare getCurrentFare() {
        return fares.currentRecord().toFare();
    }

    /** {@code updateFare} : 200 et la version en vigueur après la modification (schéma {@code FareRecord}). */
    @PutMapping("/api/v1/admin/pricing/fare")
    @PreAuthorize(ADMIN_ROLE)
    public FareRecord updateFare(
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody UpdateRequest request) {
        return fares.updatePrice(request.price());
    }

    /** {@code listFareHistory} : du plus récent au plus ancien (schéma {@code FareRecordPage}). */
    @GetMapping("/api/v1/admin/pricing/fares")
    @PreAuthorize(ADMIN_ROLE)
    public FareRecord.Page listFareHistory(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit) {
        return fares.history(cursor, limit);
    }

    /**
     * Corps {@code FareUpdate}. Le prix est lu comme un nœud JSON pour refuser tout ce qui n'est pas un entier JSON
     * (décimal, texte, booléen), sans conversion ni arrondi : voir {@link FareRules#priceXof(JsonNode)}.
     */
    static final class UpdateRequest {

        private JsonNode priceXof;

        @JsonSetter("priceXof")
        void priceXof(JsonNode value) {
            priceXof = value;
        }

        long price() {
            return FareRules.priceXof(priceXof);
        }
    }
}
