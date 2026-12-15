package sn.fidju.account;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Utilisateur lu par {@link UserDirectory}.
 *
 * <p>Données personnelles : {@link #toString()} ne montre que l'identifiant, les rôles et l'état du compte, jamais le
 * nom, le numéro ni le matricule.
 *
 * @param id identifiant Keycloak ({@code sub} du jeton)
 * @param phoneNumber numéro de téléphone
 * @param firstName prénom ; {@code null} pour un passager qui ne l'a pas renseigné (jamais pour un chauffeur ou un
 *     compte du back-office)
 * @param lastName nom ; {@code null} dans le même cas, indépendamment du prénom (un passager peut ne renseigner que l'un des deux)
 * @param language langue des notifications et des SMS, ou {@code null} si elle n'a pas été saisie
 * @param roles rôles du compte (jamais {@link Role#TABLET})
 * @param enabled compte actif
 * @param employeeNumber matricule du chauffeur (son identifiant de connexion, ADR 0010), ou {@code null} pour un compte
 *     sans profil chauffeur
 */
public record DirectoryUser(
        UUID id,
        PhoneNumber phoneNumber,
        String firstName,
        String lastName,
        Language language,
        Set<Role> roles,
        boolean enabled,
        String employeeNumber) {

    public DirectoryUser {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(phoneNumber, "phoneNumber");
        roles = Set.copyOf(roles);
    }

    @Override
    public String toString() {
        return "DirectoryUser[id=" + id + ", roles=" + roles + ", enabled=" + enabled + "]";
    }
}
