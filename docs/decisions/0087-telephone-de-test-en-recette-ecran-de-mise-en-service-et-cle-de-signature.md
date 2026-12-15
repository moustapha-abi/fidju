# 0087 — Téléphone de test en recette : écran de mise en service et clé de signature stable

- Statut : acceptée
- Date : 15 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 15 décembre 2026, dans la session de travail : « #657 A A A A A, #644 AAA, #512 1A 2A 3A, #641 A A ». La présente ADR consigne la partie « #641 A A ». Options, recommandation et garanties : commentaire de l'agent `product-owner` du 15 décembre 2026 dans #641. Chaque réponse suit la recommandation.
- Exception à, en recette seulement : ADR 0055, décision 3, règle 4 c, pour la source de l'adresse de Keycloak : fixée à la compilation, et non lue dans la configuration gérée. Le texte de l'ADR 0055 n'est pas modifié.
- Complète : ADR 0040 (client par appareil, écran de la clé publique, enrôlement par le technicien d'ABI), ADR 0055 (connexion du chauffeur), ADR 0072, décision 4 (page protégée des APK) et son point ouvert sur la clé de signature de recette.
- Numérotation : 0087 était libre sur `main` et sur les branches distantes le 15 décembre 2026 (précédente : 0086, même branche).
- Issues et pull requests : #641, #433 (diffusion des APK), PR #648 (débogage de la vue web coupé en recette).

## Contexte

L'APK chauffeur de recette s'arrête au démarrage, faute d'identifiant de client Keycloak. Cet identifiant est propre à chaque appareil (ADR 0040), alors que la page des APK publie un seul fichier pour tous (ADR 0072). De plus, la clé de signature change à chaque compilation : il faut désinstaller l'app avant chaque version, ce qui efface la clé de l'appareil et oblige à refaire l'enrôlement.

## Décision

1. **Un seul APK, avec un écran de mise en service présent dans les compilations de recette seulement.** On y colle l'identifiant de la fiche créée au back-office ; l'app affiche sa clé publique et son empreinte ; le technicien lance `infra/scripts/enroler-tablette.sh`. Options écartées : B, un APK par téléphone, identifiant fixé à la compilation ; C, attendre la configuration gérée par la MDM.
2. **Une clé de signature stable, réservée à la recette, jamais celle des stores.** Option écartée : B, clé changeante et nouvel enrôlement à chaque version.

La configuration gérée par la MDM reste la cible pour la flotte.

## Garanties demandées par `conformite`

Elles accompagnaient l'option « A + A » et s'imposent aux pull requests de mise en œuvre :

- écran absent hors recette, avec un test ;
- adresses figées à la compilation : elles ne se saisissent pas sur le téléphone ;
- identifiant au format `fidju-tablette-<UUID>`, verrouillé après la mise en service ;
- clé publique et empreinte seules affichées ;
- empreinte comparée par le technicien avant l'action `creer` du script ;
- client Keycloak désactivé en fin d'essai ;
- clé de signature dans un environnement GitHub limité à `main`, de préférence distinct de `recette` ;
- empreinte du certificat contrôlée en CI.

## Précisions de l'équipe

- **Adresse de Keycloak.** L'ADR 0055 (décision 3, règle 4 c) la fait lire dans la configuration gérée. Sans MDM, l'APK de recette la reçoit à la compilation, comme le demande la garantie « adresses figées ». C'est une dérogation limitée à la recette : la liste blanche de navigation et les autres règles restent inchangées, et la flotte suit l'ADR 0055.
- **Fin d'essai.** Le script n'a aucune action de réactivation et refuse de recréer un client désactivé. Un nouvel essai sur le même téléphone demande donc une nouvelle fiche, un nouvel identifiant et une nouvelle mise en service.

## Ce qui reste ouvert

- **APK passager** : la question portait sur l'app chauffeur. L'usage de la même clé pour l'APK passager n'est pas tranché.
- **APK débogable** : l'APK de recette reste débogable par `adb`, à traiter avec la signature stable. D'ici là, comptes fictifs seulement et débogage USB coupé sur les téléphones de test.
- **Prise de service** : l'essai se limite à la connexion tant que la file locale et la base chiffrée ne sont pas branchées dans l'app (#612).
- **Positions** : aucune n'est envoyée aujourd'hui. Avant de brancher le suivi en recette, il faut l'option A de C34 (`infra/recette/README.md`) ou une décision écrite du titulaire pour ses propres positions.

## À vérifier sur un téléphone

- Une mise à jour signée par la même clé garde la clé de l'appareil et l'identifiant.
- La désinstallation les efface (comportement connu d'Android, non vérifié ici).

## Conséquences

- Agent `design` : maquette de l'écran de mise en service (saisie, format refusé, clé et empreinte, identifiant verrouillé).
- Agent `mobile` : écran et tests des garanties ; aucune valeur d'un appareil fixée à la compilation.
- Agent `devops` : fiche de génération de la clé, environnement GitHub, signature et contrôle du certificat en CI ; fiche d'enrôlement d'un téléphone de test ; `infra/docs/diffusion-apk-recette.md` mis à jour (clé changeante, limites de l'APK).
- Agent `conformite` : revue des pull requests de mise en œuvre (`validation-humaine`, authentification).
- Agent `qa` : essai de connexion sur téléphone réel avec un compte fictif, puis mise à jour de l'APK sans nouvel enrôlement.
- Titulaire, plus tard : générer la clé et la saisir dans un secret GitHub, selon la fiche de `devops`. Aucun agent ne la crée ni ne la lit.
- Aucune autre ADR n'est modifiée.
