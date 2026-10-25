# 0021 — Session de la tablette et fermeture du service

- Statut : acceptée
- Date : 24 octobre 2026
- Décideur : Moustapha, product owner (arbitrage écrit du 24 octobre 2026, issue #24)
- Complète l'ADR 0010, sans la remplacer.

## Contexte

L'ADR 0010 laissait à fixer la durée maximale et la durée d'inactivité de la session de la tablette. La revue de conformité de la PR #22 (constat B7) relève qu'aucune fermeture forcée ni automatique d'un service n'est prévue. Un service oublié laisse le véhicule « en service » :

- les positions continuent à la cadence de service, diffusées en direct et rattachées au chauffeur ;
- les encaissements peuvent être imputés à un chauffeur absent ;
- aucune remise de caisse n'a lieu (ADR 0012).

## Décision

La proposition de la conformité est adoptée (`docs/conformite/revue-pr-22-arbitrages.md`, point 2 des arbitrages proposés) :

- **Verrouillage.** La tablette se verrouille après 30 minutes d'inactivité hors course. Le chauffeur ressaisit alors son mot de passe.
- **Durée de session.** Une session dure 12 heures au plus.
- **Fermeture automatique.** Le service se ferme automatiquement à la fin du créneau planifié, plus la tolérance, ou à la durée maximale.
- **Fermeture par le gestionnaire.** Une route permet au gestionnaire de fermer un service.
- **Expiration de la session.** La tablette repasse au régime hors service (ADR 0011).

## Conséquences

- Les durées se règlent dans Keycloak, sur le client de l'app chauffeur (ADR 0010).
- La tolérance de fin de créneau reste un paramètre, à fixer avec L1-DRV-04 (planning des services).
- Une course en cours n'est pas interrompue par le verrouillage, puisque celui-ci ne joue que hors course. Le comportement d'une fermeture automatique pendant une course reste à préciser dans la story.
- La proposition de L1-ACC-02 « la session n'expire pas tant qu'un service est ouvert » est écartée.
- Le contrat d'API reçoit la route de fermeture par le gestionnaire. La fermeture automatique déclenche la remise de caisse (ADR 0012).
