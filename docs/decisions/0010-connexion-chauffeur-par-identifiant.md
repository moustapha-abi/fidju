# 0010 — Connexion du chauffeur par identifiant et mot de passe

- Statut : acceptée
- Date : 23 octobre 2026
- Décideur : Moustapha, product owner (arbitrage écrit du product owner du 23 octobre 2026)

## Contexte

Deux sources se contredisaient sur la connexion du chauffeur à la tablette. La section 8 du dossier de conception prévoyait un code SMS, comme pour les passagers. La story L1-ACC-02 parlait d'un « identifiant ». La tablette est fixée au tricycle et partagée par les chauffeurs qui conduisent ce tricycle.

## Décision

- Le chauffeur se connecte sur la tablette avec un identifiant, son matricule, et un mot de passe. L'administrateur les crée dans Keycloak. Les chauffeurs n'ont pas de code SMS.
- Les passagers gardent la connexion par code SMS. Le back-office garde la connexion par mot de passe et double facteur.
- La déconnexion en fin de service est obligatoire, puisque la tablette est partagée. Une session laissée ouverte expire au bout d'un délai paramétrable.

## Conséquences

- La tablette s'authentifie directement auprès de Keycloak (flux OIDC standard, client public de l'app chauffeur). Le cœur n'expose aucune route de connexion pour les chauffeurs et ne voit jamais leur mot de passe.
- Le matricule (`employeeNumber`) sert de nom d'utilisateur dans Keycloak. Il est donc unique et sa modification change l'identifiant de connexion.
- Les routes de code SMS sont réservées aux passagers. Aucun code n'est envoyé à un numéro rattaché à un compte chauffeur ou back-office, et la réponse reste identique pour ne rien révéler. Aucun jeton n'est délivré par code SMS à un compte qui a un autre rôle que `PASSENGER`.
- Après la fermeture du service, l'app chauffeur met fin à la session Keycloak et revient à l'écran de connexion.
- La durée maximale et la durée d'inactivité de la session de la tablette se règlent dans Keycloak, sur le client de l'app chauffeur. Leurs valeurs restent à fixer. L'expiration de la session ne ferme pas le service : le chauffeur le retrouve en se reconnectant.
- Un chauffeur désactivé ne peut plus se connecter : ses sessions sont révoquées et l'API refuse ses jetons.
- La remise du mot de passe initial (mot de passe temporaire, changement à la première connexion) reste à préciser.
- La section 8 du dossier de conception est corrigée en conséquence.
