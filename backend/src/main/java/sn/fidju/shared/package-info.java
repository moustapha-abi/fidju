/**
 * Paquet technique partagé du cœur (ADR 0015, {@code docs/conception/evenements-modules.md}, règle 9) : générateur
 * d'identifiants, horloge, types de valeur du contrat employés par plusieurs modules ({@link sn.fidju.shared.PhoneNumber},
 * {@link sn.fidju.shared.Language}). Aucune règle métier.
 *
 * <p>Temps réel ({@code docs/api/websocket.md}) : point de connexion STOMP {@code /ws} et courtier en mémoire
 * ({@code RealtimeConfiguration}), enveloppe des messages ({@link sn.fidju.shared.RealtimeMessage}) posée par
 * {@link sn.fidju.shared.RealtimePublisher}, que chaque module appelle pour ses destinations (règle 8 de
 * {@code docs/conception/evenements-modules.md}), refus d'une trame ({@link sn.fidju.shared.RealtimeRefusal}). Le
 * contrôle d'accès des trames reçues est fait par la sécurité du module Comptes.
 *
 * <p>Module ouvert : tous les modules du domaine peuvent en utiliser les types.
 */
@ApplicationModule(displayName = "Partagé", type = ApplicationModule.Type.OPEN)
package sn.fidju.shared;

import org.springframework.modulith.ApplicationModule;
