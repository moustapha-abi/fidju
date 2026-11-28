# Diffusion des APK de test sur la recette (L1-OPS-02a)

Issue #433, partie 1. Ce document compare les canaux possibles pour donner aux testeurs un lien d'installation stable des APK Android « recette », et recommande l'un d'eux. Aucun canal n'est branché : chacun demande un geste humain (compte, secret ou paiement).

## Ce que la CI produit déjà

Après chaque fusion sur `main` qui touche `mobile/` ou le workflow `mobile.yml` (job `apk-recette` de `.github/workflows/mobile.yml`, après analyse et tests) :

| Artefact | Contenu |
| --- | --- |
| `fidju-passager-recette.apk` | App passager, `FIDJU_API_BASE_URL=https://recette.fidju.sn`, `FIDJU_KEYCLOAK_ISSUER=https://recette.fidju.sn/auth/realms/fidju` |
| `fidju-chauffeur-recette.apk` | App chauffeur, mêmes adresses |

- Compilation de débogage : Android signe lui-même avec une clé de débogage générée sur l'agent de CI. Aucune clé du projet, aucun secret ; une APK de débogage ne se publie pas sur Google Play.
- Les fichiers sont déposés tels quels (sans zip), conservés 30 jours. Pour les télécharger, il faut un compte GitHub ayant accès au dépôt : c'est le manque que les canaux ci-dessous comblent.
- Les adresses sont publiques et les APK ne contiennent aucun secret.

## SMS et paiement en recette : état réel et état cible

Ce n'est pas une garantie que le canal de diffusion apporte ; c'est à contrôler côté recette.

- **SMS, état actuel** : le cœur lit `FIDJU_NOTIFICATION_SMS_PROVIDER` (`backend/src/main/resources/application.yml`, `fidju.notification.sms.provider`), dont la valeur par défaut est `fake` : le faux fournisseur n'envoie rien. `infra/recette/compose.yaml` pose `FIDJU_SMS_PROVIDER`, un nom que le cœur ne lit pas : il n'a aucun effet, et le faux fournisseur n'est actif que par défaut. Conséquence : tant que le suivi #353 n'est pas livré, le passager ne reçoit aucun code et ne peut pas se connecter en recette.
- **SMS, état cible** (ADR 0062, décision 4 ; ADR 0052, D5) : pas de faux fournisseur ni de code fixe en recette. Envoi réel seulement vers une liste fermée de numéros de test (secret de recette tenu hors du dépôt), avec plafond quotidien et refus par défaut. Conséquence pour les testeurs : un testeur ne peut se connecter que si son numéro figure dans cette liste, saisie par un humain ; il en est informé et son compte de recette est supprimé en fin de recette.
- **Paiement** : le faux fournisseur est un état actuel de la recette, pas un contrôle de sécurité. Il ne doit pas servir de raison pour élargir le cercle des testeurs.

## Canal sans nouveau secret : la publication par le déploiement de la recette

Le déploiement de la recette (`.github/workflows/recette.yml`) envoie par SSH une archive de `infra/recette` seulement, avec des secrets `RECETTE_*` de l'environnement `recette`. Y déposer les APK exigerait de changer ce workflow et le script imposé côté serveur (`infra/scripts/fidju-deploiement.sh`, deux opérations seulement), et de lire les artefacts depuis un workflow d'environnement : cela touche au chemin de déploiement du serveur et se fait en pull request séparée, avec l'accord du product owner. Rien n'est activé ici.

## Comparaison

| Critère | A. Page protégée sur `recette.fidju.sn` | B. Firebase App Distribution | C. Piste de test interne Google Play |
| --- | --- | --- | --- |
| Gestes humains | Choisir la protection ; relire la pull request d'infrastructure ; saisir dans l'environnement GitHub `recette` un éventuel secret de publication (fiche de la pull request #75) | Créer un projet Firebase (compte Google), ajouter les testeurs, créer un compte de service et saisir sa clé dans GitHub | Compte développeur Google Play (paiement, vérification d'identité de Kanuuren SUARL), fiche de l'app, clé d'envoi, liste de testeurs |
| Coût | Aucun nouveau service (serveur de recette existant) | Gratuit | 25 USD une fois pour le compte ; à prévoir de toute façon pour la publication |
| Protection de l'accès | À construire : authentification de base Caddy (mot de passe partagé) ; plus faible qu'un compte nominatif, suffisante pour des APK de recette sans donnée réelle | Invitation par courriel ; le testeur ouvre le lien avec un compte Google | Liste de courriels (comptes Google) ; installation par le Play Store |
| Lien stable | Oui : une adresse fixe par app, toujours la dernière version | Non : lien d'invitation par version | Oui : lien de la piste |
| Installation sur le téléphone | Télécharger, autoriser les « sources inconnues » | Idem, via l'app App Tester | La plus simple, mises à jour automatiques |
| Conformité | Aucun secret dans les APK ; l'accès protégé évite d'exposer l'app et la recette à tous ; aucune donnée chez un nouveau tiers. Données traitées : adresses IP des journaux Caddy (hébergées chez OVHcloud), numéros de la liste fermée, comptes Keycloak de recette | Courriels des testeurs chez Google, avec transfert possible hors du Sénégal : à inscrire au registre des traitements et à traiter pour la CDP | Idem Firebase (courriels, transfert hors du Sénégal, registre, CDP). Avant toute version : section « Sécurité des données » de la Play Console et déclaration de localisation de l'app chauffeur ; la compilation de publication est encore signée avec la clé de débogage (`build.gradle.kts` des deux apps) ; réserve de l'ADR 0052 : revue des stores sans code fixe à reposer avant la soumission publique |
| Délai | Court (pull request d'infrastructure) | Court après les gestes humains | Long (compte, vérification, revue de la première version) |
| iOS | Hors périmètre | Hors périmètre | Hors périmètre |

## Recommandation

Court terme : **canal A, page protégée sur `recette.fidju.sn`**, avec authentification de base Caddy sur un chemin dédié. Raisons : aucun compte tiers ni paiement, lien stable, les testeurs n'ont pas besoin de compte Google, aucune donnée chez un nouveau tiers.

Exigences pour la future pull request d'infrastructure (label `validation-humaine`, revue `conformite`) :

- empreinte bcrypt du mot de passe hors du dépôt ; mot de passe long, transmis aux testeurs par un autre canal que le lien, et changé au départ d'un testeur ;
- HTTPS seul, pas de listage du dossier, lecture seule ;
- en-tête `Authorization` masqué dans les journaux Caddy ;
- empreintes SHA-256 publiées à côté des APK ;
- publication seulement depuis un artefact d'une exécution sur `main`.

Moyen terme : **canal C** quand le compte Google Play sera créé pour la publication (il faudra alors des paquets signés par la clé d'envoi, hors de cette partie).

Firebase App Distribution est écarté : il ajoute un compte et une clé de service pour un résultat moins stable (lien par version) que le canal A.

## Limites de l'APK de débogage

- La clé de débogage est régénérée à chaque compilation : chaque version doit être désinstallée avant d'installer la suivante (données locales perdues).
- Même identifiant d'application que la production (`sn.fidju.passager`, `sn.fidju.chauffeur`) : ne pas installer sur un téléphone qui recevra la version de production.
- APK débogable : testeurs nommés et peu nombreux, données fictives seulement, installation par le lien officiel seulement (jamais un fichier recopié ou relayé).
- L'APK chauffeur ne va pas sur un téléphone de flotte en service sans que les chauffeurs en soient informés.
- Performances non représentatives de la version de publication.

## Gestes humains

1. Le product owner choisit le canal (décision de périmètre).
2. Canal A : une pull request d'infrastructure (agent `devops`, partie suivante) ajoute le bloc Caddy, un dossier servi en lecture seule et la publication des APK depuis l'artefact de CI ; le product owner saisit tout secret nouveau dans l'environnement `recette`. Aucun agent ne modifie le serveur à la main.
3. Canal C : le product owner ou le représentant de Kanuuren SUARL crée le compte Google Play et paie les frais.
