# Diffusion des APK de test sur la recette (L1-OPS-02a)

Issue #433, partie 1. Ce document compare les canaux possibles pour donner aux testeurs un lien d'installation stable des APK Android « recette », et recommande l'un d'eux. Aucun canal n'est branché : chacun demande un geste humain (compte, secret ou paiement).

## Ce que la CI produit déjà

Après chaque fusion sur `main` qui touche `mobile/` (job `apk-recette` de `.github/workflows/mobile.yml`, après analyse et tests) :

| Artefact | Contenu |
| --- | --- |
| `fidju-passager-recette.apk` | App passager, `FIDJU_API_BASE_URL=https://recette.fidju.sn`, `FIDJU_KEYCLOAK_ISSUER=https://recette.fidju.sn/auth/realms/fidju` |
| `fidju-chauffeur-recette.apk` | App chauffeur, mêmes adresses |

- Compilation de débogage : Android signe lui-même avec une clé de débogage générée sur l'agent de CI. Aucune clé du projet, aucun secret ; une APK de débogage ne se publie pas sur Google Play.
- Les fichiers sont déposés tels quels (sans zip), conservés 30 jours. Pour les télécharger, il faut un compte GitHub ayant accès au dépôt : c'est le manque que les canaux ci-dessous comblent.
- Les adresses sont publiques ; la recette tourne avec les faux fournisseurs de SMS et de paiement (`FIDJU_SMS_PROVIDER=fake`, `FIDJU_PAYMENT_PROVIDER=fake`, `infra/recette/compose.yaml`). Aucun SMS réel n'est envoyé.

## Canal sans nouveau secret

Le déploiement de la recette (`.github/workflows/recette.yml`) envoie par SSH une archive de `infra/recette` seulement, avec des secrets `RECETTE_*` de l'environnement `recette`. Y déposer les APK exigerait de changer ce workflow et le script imposé côté serveur (`infra/scripts/fidju-deploiement.sh`, deux opérations seulement), et de lire les artefacts depuis un workflow d'environnement : cela touche au chemin de déploiement du serveur et se fait en pull request séparée, avec l'accord du product owner. Rien n'est activé ici.

## Comparaison

| Critère | A. Page protégée sur `recette.fidju.sn` | B. Firebase App Distribution | C. Piste de test interne Google Play |
| --- | --- | --- | --- |
| Gestes humains | Choisir la protection ; relire la pull request d'infrastructure ; saisir dans l'environnement GitHub `recette` un éventuel secret de publication (fiche de la pull request #75) | Créer un projet Firebase (compte Google), ajouter les testeurs, créer un compte de service et saisir sa clé dans GitHub | Compte développeur Google Play (paiement, vérification d'identité de Kanuuren SUARL), fiche de l'app, clé d'envoi, liste de testeurs |
| Coût | Aucun nouveau service (serveur de recette existant) | Gratuit | 25 USD une fois pour le compte ; à prévoir de toute façon pour la publication |
| Protection de l'accès | À construire : authentification de base Caddy (mot de passe partagé) ; plus faible qu'un compte nominatif, suffisante pour des APK de recette sans donnée réelle | Invitation par courriel ; le testeur ouvre le lien avec un compte Google | Liste de courriels (comptes Google) ; installation par le Play Store |
| Lien stable | Oui : une adresse fixe par app, toujours la dernière version | Non : lien d'invitation par version | Oui : lien de la piste |
| Installation sur le téléphone | Télécharger, autoriser les « sources inconnues » | Idem, via l'app App Tester | La plus simple, mises à jour automatiques |
| Conformité | Aucun secret dans les APK, faux fournisseurs en recette ; l'accès protégé évite d'exposer l'app et la recette à tous ; aucune donnée de testeur chez un tiers | Courriels des testeurs chez Google : à mentionner au registre de traitement | Idem Firebase ; une app qui s'authentifie auprès de la recette passe la revue des stores : à n'engager qu'avec le dossier de conformité des stores |
| Délai | Court (pull request d'infrastructure) | Court après les gestes humains | Long (compte, vérification, revue de la première version) |
| iOS | Hors périmètre | Hors périmètre | Hors périmètre |

## Recommandation

Court terme : **canal A, page protégée sur `recette.fidju.sn`**, avec authentification de base Caddy sur un chemin dédié (mot de passe partagé, hors du dépôt, généré sur le serveur par `infra/scripts/preparer-deploiement.sh` comme les autres mots de passe de la recette). Raisons : aucun compte tiers ni paiement, lien stable, les testeurs n'ont pas besoin de compte Google, aucune donnée de testeur chez un tiers.

Moyen terme : **canal C** quand le compte Google Play sera créé pour la publication (il faudra alors des paquets signés par la clé d'envoi, hors de cette partie).

Firebase App Distribution est écarté : il ajoute un compte et une clé de service pour un résultat moins stable (lien par version) que le canal A.

## Gestes humains

1. Le product owner choisit le canal (décision de périmètre).
2. Canal A : une pull request d'infrastructure (agent `devops`, partie suivante) ajoute le bloc Caddy, un dossier servi en lecture seule et la publication des APK depuis l'artefact de CI ; le product owner saisit tout secret nouveau dans l'environnement `recette`. Aucun agent ne modifie le serveur à la main.
3. Canal C : le product owner ou le représentant de Kanuuren SUARL crée le compte Google Play et paie les frais.
