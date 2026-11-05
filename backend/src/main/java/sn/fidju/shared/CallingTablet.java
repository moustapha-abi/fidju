package sn.fidju.shared;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Tablette appelante de la requête en cours (contrat 3.2.0, section « Sécurité et rôles », règle « Tablette
 * appelante » ; ADR 0040, point 5) : la fiche {@code Tablet} résolue d'après le client émetteur du jeton ({@code azp}),
 * jamais d'après une donnée envoyée par l'app.
 *
 * <p>Posée par la sécurité du cœur ({@code sn.fidju.account.security}), après les contrôles d'entrée de tout jeton
 * {@code DRIVER} ou {@code TABLET} (rôle selon le flux, tablette identifiée, tablette non révoquée), avant la lecture
 * de la clé {@code Idempotency-Key}. Les routes des modules la lisent par {@link #required()} : le véhicule et le
 * service qu'elles touchent viennent d'elle.
 *
 * @param tabletId identifiant de la fiche de la tablette
 * @param vehicleId véhicule associé à la réception de la requête, {@code null} si la tablette est libre
 * @param associatedAt heure de l'association en cours, {@code null} si la tablette est libre
 */
public record CallingTablet(UUID tabletId, UUID vehicleId, Instant associatedAt) {

    /** Attribut de requête sous lequel la sécurité du cœur pose la tablette appelante. */
    public static final String REQUEST_ATTRIBUTE = CallingTablet.class.getName();

    public CallingTablet {
        Objects.requireNonNull(tabletId, "tabletId");
        if ((vehicleId == null) != (associatedAt == null)) {
            throw new IllegalArgumentException("Véhicule et heure d'association vont ensemble.");
        }
    }

    /** Tablette appelante de la requête en cours ; vide hors requête ou pour un jeton ni {@code DRIVER} ni {@code TABLET}. */
    public static Optional<CallingTablet> current() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            return Optional.empty();
        }
        return attributes.getAttribute(REQUEST_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST) instanceof CallingTablet tablet
                ? Optional.of(tablet)
                : Optional.empty();
    }

    /**
     * Tablette appelante obligatoire, sur une route {@code DRIVER} ou {@code TABLET}. Son absence ne se produit que si
     * les contrôles d'entrée n'ont pas été faits : refus d'accès ({@code 403 FORBIDDEN}), jamais un repli sur une donnée
     * de la requête.
     *
     * @throws AccessDeniedException si la tablette appelante n'a pas été résolue pour cette requête
     */
    public static CallingTablet required() {
        return current().orElseThrow(() -> new AccessDeniedException("Tablette appelante non résolue."));
    }

    /** Vrai si la tablette est associée à un véhicule. */
    public boolean isAssociated() {
        return vehicleId != null;
    }

    /** Vrai si la tablette est associée à ce véhicule. */
    public boolean isOn(UUID vehicle) {
        return vehicleId != null && vehicleId.equals(vehicle);
    }
}
