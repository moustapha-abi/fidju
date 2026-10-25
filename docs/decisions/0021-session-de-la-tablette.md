# 0021 — Session de la tablette et fermeture du service

- Statut : acceptée
- Date : 24 octobre 2026
- Décideur : Moustapha, product owner (arbitrage écrit du 24 octobre 2026, issue #24)
- Remplace en partie l'ADR 0010. Seule change sa conséquence « L'expiration de la session ne ferme pas le service : le chauffeur le retrouve en se reconnectant ». Le reste de l'ADR 0010 est inchangé.

## Contexte

L'ADR 0010 laissait à fixer la durée maximale et la durée d'inactivité de la session de la tablette. Elle prévoyait qu'une session expirée laisse le service ouvert.

La revue de conformité de la PR #22 (constat B7) relève qu'aucune fermeture forcée ni automatique d'un service n'est prévue. Un service oublié, ou une session expirée sans fermeture, laisse le véhicule « en service ». Trois conséquences :

- les positions continuent à la cadence de service, diffusées en direct et rattachées au chauffeur ;
- les encaissements peuvent être imputés à un chauffeur absent ;
- aucune remise de caisse n'a lieu (ADR 0012).

## Décision

La proposition de la conformité est adoptée (`docs/conformite/revue-pr-22-arbitrages.md`, point 2 des arbitrages proposés) :

- **Verrouillage par l'app.** Après 30 minutes d'inactivité hors course, l'app chauffeur verrouille l'écran et demande au chauffeur de ressaisir son mot de passe. La session et le service restent ouverts.
- **Durée maximale de session : 12 heures.**
- **Fermeture automatique du service** dans deux cas : à la fin du créneau planifié, plus la tolérance ; ou à la durée maximale.
- **Fermeture par le gestionnaire**, par une route dédiée.
- **Expiration de la session.** Le service est fermé, et la tablette repasse au régime hors service (ADR 0011).

## Conséquences

- La durée maximale de 12 heures se règle dans Keycloak, sur le client de l'app chauffeur (ADR 0010).
- La durée d'inactivité de la session Keycloak est au moins égale à la durée de verrouillage. Sinon, la session expirerait, et le service serait fermé, là où l'arbitrage prévoit un simple verrouillage.
- La tolérance de fin de créneau reste un paramètre, à fixer avec L1-DRV-04 (planning des services).
- Le verrouillage ne joue que hors course. Le comportement d'une fermeture automatique pendant une course reste à préciser dans la story.
- Toute fermeture d'un service crée la remise de caisse (ADR 0012), qu'elle soit automatique, faite par le gestionnaire ou due à l'expiration de la session.
- La proposition « la session n'expire pas tant qu'un service est ouvert », retirée de L1-ACC-02, reste écartée. La question ouverte de L1-ACC-02 sur l'expiration pendant un service est à aligner sur cette décision.
- Le contrat d'API reçoit la route de fermeture par le gestionnaire. Il fixe aussi les rôles autorisés et la journalisation de chaque fermeture forcée.
