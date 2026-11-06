package sn.fidju.driver;

import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.driver.CashHandoverService.CashHandoverFilter;
import sn.fidju.driver.CashHandoverViews.CashHandover;
import sn.fidju.driver.CashHandoverViews.CashHandoverPage;
import sn.fidju.shared.CallingTablet;

/**
 * Routes des remises de caisse (tag {@code driver} du contrat, L1-DRV-02, partie 1) : {@code listCashHandovers} et
 * {@code getCashHandover}. Les rôles reprennent l'extension {@code x-roles} de chaque opération. Les erreurs sont rendues
 * par {@link DriverProblemHandler}.
 *
 * <p>Périmètre du lecteur ({@link CashHandoverReader}) : le chauffeur ne voit que ses propres remises (ADR 0012,
 * conséquences), et seulement celles des services sur le véhicule de la tablette appelante (règle « Tablette
 * appelante ») ; une remise hors périmètre est traitée comme inconnue ({@code 404 RESOURCE_NOT_FOUND}).
 *
 * <p>Pas encore (partie 2) : {@code validateCashHandover} ({@code POST /api/v1/cash-handovers/{cashHandoverId}/validate}),
 * absente comme toute route du contrat non réalisée.
 */
@RestController
class CashHandoverController {

    /** {@code x-roles} de {@code listCashHandovers} et de {@code getCashHandover}. */
    static final String READ_ROLES = "hasAnyRole('DRIVER', 'FLEET_MANAGER', 'ADMIN')";

    private final CashHandoverService handovers;

    CashHandoverController(CashHandoverService handovers) {
        this.handovers = handovers;
    }

    /** {@code listCashHandovers} : date de création décroissante (schéma {@code CashHandoverPage}). */
    @GetMapping("/api/v1/cash-handovers")
    @PreAuthorize(READ_ROLES)
    public CashHandoverPage listCashHandovers(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "status", required = false) CashHandoverStatus status,
            @RequestParam(name = "driverId", required = false) UUID driverId) {
        return handovers.list(reader(), new CashHandoverFilter(status, driverId), cursor, limit);
    }

    /** {@code getCashHandover} : la remise (schéma {@code CashHandover}), ou {@code 404} hors périmètre. */
    @GetMapping("/api/v1/cash-handovers/{cashHandoverId}")
    @PreAuthorize(READ_ROLES)
    public CashHandover getCashHandover(@PathVariable("cashHandoverId") UUID cashHandoverId) {
        return handovers.find(cashHandoverId, reader())
                .orElseThrow(() -> new DriverException(DriverErrorCode.RESOURCE_NOT_FOUND, "Remise de caisse inconnue."));
    }

    /**
     * Lecteur de la requête en cours. Pour un chauffeur, le véhicule vient de la tablette appelante posée par la sécurité
     * du cœur, jamais d'une donnée de la requête ; sans tablette résolue, aucune remise n'est visible.
     */
    private static CashHandoverReader reader() {
        UUID userId = DriverActor.requiredUserId();
        UUID callingVehicle = CallingTablet.current().map(CallingTablet::vehicleId).orElse(null);
        return CashHandoverReader.of(userId, DriverActor.currentAuthorities(), callingVehicle);
    }
}
