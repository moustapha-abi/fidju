/**
 * Paquet technique partagé du cœur (ADR 0015, {@code docs/conception/evenements-modules.md}, règle 9) : générateur
 * d'identifiants, horloge, types de valeur du contrat employés par plusieurs modules ({@link sn.fidju.shared.PhoneNumber},
 * {@link sn.fidju.shared.Language}). Aucune règle métier.
 *
 * <p>Module ouvert : tous les modules du domaine peuvent en utiliser les types.
 */
@ApplicationModule(displayName = "Partagé", type = ApplicationModule.Type.OPEN)
package sn.fidju.shared;

import org.springframework.modulith.ApplicationModule;
