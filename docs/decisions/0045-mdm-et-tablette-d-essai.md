# 0045 — Gestion des tablettes (MDM) et tablette d'essai

- Statut : acceptée
- Date : 5 novembre 2026
- Décideur : Moustapha, product owner titulaire. Message écrit du 5 novembre 2026, 23 h 33 (heure de Dakar), « Ok », en réponse à la présentation des comparatifs des agents `devops` (MDM gratuite) et `product-owner` (tablettes et cartes SIM), qui posait trois décisions : valider ManageEngine Free comme MDM du pilote sous réserve d'un essai ; comptes MDM au nom d'ABI pendant le pilote ; achat d'une seule tablette pour l'essai.
- Complète : ADR 0003 (tablette comme tracker, mode kiosque par MDM), ADR 0019 (appels par l'app), ADR 0040 (identité de la tablette, provisionnement par la MDM : « le choix de la MDM n'est pas encore fait »)
- Numérotation : le numéro 0042 est pris par un brouillon (branche `lot1/decisions-arbitrages-5-novembre-bis`), d'où 0045 après 0043 et 0044.

## Contexte

Les ADR 0003, 0019 et 0040 imposent une gestion des tablettes (MDM) Android Enterprise : mode kiosque sur la seule app chauffeur, navigateur limité à la page de connexion Keycloak, composeur, journal d'appels et SMS inaccessibles, configuration gérée de l'app, heure imposée, mises à jour à distance, app privée, verrouillage et effacement à distance, protection après réinitialisation d'usine. Le choix de la MDM restait ouvert (ADR 0040).

Le 5 novembre 2026, le product owner titulaire a demandé une MDM gratuite, et indiqué que le pilote pourrait démarrer avec 8 tricycles au lieu de 3. La décision sur le nombre de tricycles n'est pas prise : l'ADR 0002 reste en vigueur jusqu'à confirmation. Les comparatifs portent sur les deux hypothèses : 4 ou 5 tablettes, ou 9 ou 10, rechange comprise.

Comparatifs versés au dépôt :

- `docs/backlog/actions/comparatif-mdm-2026-11-06.md` (agent `devops`) ;
- `docs/backlog/actions/chiffrage-tablettes-sim-2026-11-06.md` (agent `product-owner`).

Constats principaux :

- **ManageEngine Mobile Device Manager Plus, édition Free**, est la seule offre gratuite qui couvre, d'après sa documentation, le kiosque Android Enterprise, la configuration gérée, l'app privée, le verrouillage, l'effacement et la protection après réinitialisation, jusqu'à 25 appareils, en cloud. Elle n'a qu'un compte d'administration et ne documente pas le retour d'état d'application. L'édition sur site exige Windows Server.
- L'**Android Management API de Google** utilisée directement est réservée aux éditeurs EMM commerciaux par ses conditions d'usage : elle n'est pas permise pour une solution interne.
- **Headwind MDM Community** (open source) n'a ni kiosque, ni verrouillage, ni effacement.
- Miradore, Fleet, TinyMDM, AirDroid Business et Intune : kiosque payant ou simple essai.
- Aucune fiche officielle ne confirme qu'une des tablettes étudiées passe un appel vocal avec sa carte SIM, ce que demande l'ADR 0019. La documentation de ManageEngine indique aussi que le composeur peut s'ouvrir par intention en mode kiosque.

## Décision

1. **MDM du pilote : ManageEngine Mobile Device Manager Plus, édition Free, en cloud, sur le centre de données européen de Zoho**, en appareil entièrement géré avec kiosque à une seule app, **sous réserve de l'essai du point 3**.
2. **Titulaire des comptes MDM** (compte ManageEngine et entreprise Android Enterprise) : **ABI pendant le pilote**, avec un compte nominatif du technicien d'ABI protégé par une validation en deux étapes, et un **transfert prévu à Kanuuren SUARL**. Écart assumé avec la règle des comptes au nom de l'exploitant (ADR 0017 et 0036), dû au compte d'administration unique de l'édition Free.
3. **Tablette d'essai** : achat d'**une seule Samsung Galaxy Tab Active5, référence SM-X306B** (version 4G avec emplacement SIM), avant toute commande en série. L'essai suit la fiche `docs/backlog/actions/essai-tablette-mdm.md`. La commande en série n'est passée qu'après un essai réussi, notamment l'appel vocal lancé par l'app avec la SIM.

## Conséquences

- **Gestes humains** (product owner titulaire, ou la personne qu'il désigne ; aucun agent ne les fait) : création du compte Zoho et ManageEngine sur le centre européen et acceptation des conditions ; liaison d'Android Enterprise et acceptation du contrat Managed Google Play ; choix du compte Google de réactivation (protection après réinitialisation) ; achat de la tablette d'essai ; publication des versions de l'app privée avec l'APK signé.
- **Questions encore ouvertes**, à trancher avant la commande en série :
  - compte Google de réactivation : lequel, détenu par qui ;
  - clé de signature de l'app chauffeur et voie de distribution (app privée créée depuis la console, ou publication ciblée depuis la Play Console de Kanuuren, ADR 0036) ;
  - budget de repli si la gratuité disparaît ou si l'essai révèle un manque : édition Professional, de l'ordre de 120 à 240 USD par an, sans réenrôlement.
- **Données personnelles** : la MDM voit le modèle, le numéro de série, l'IMEI, le numéro de SIM et les apps installées. La géolocalisation propre à la MDM est **désactivée** (mesure M10 du dossier CDP) ; le mode « appareil perdu » ne sert qu'en cas de vol, sur décision écrite. Zoho (Union européenne) et Google deviennent destinataires : l'agent `conformite` met à jour le registre des traitements, le dossier CDP et la ligne X13 de la politique de confidentialité, et qualifie les transferts.
- **Agent `devops`** : configuration cible, procédure d'enrôlement articulée avec l'enrôlement Keycloak de l'ADR 0040, runbooks (vol, panne, rechange, mise à jour de l'app, perte du compte d'administration).
- **Agent `mobile`** : déclaration des paramètres gérés dans l'APK, écran d'enrôlement par code QR (ADR 0040), compatibilité avec le kiosque (onglet de connexion, appel), chiffrage de l'effacement du journal d'appels (ADR 0019).
- **Cartes SIM** (issue #14) : les forfaits doivent inclure de la voix (ADR 0019). L'offre recommandée par le chiffrage, sous réserve du test terrain, est Orange Illimix 2 500 F par mois, avec des lignes au nom de Kanuuren SUARL.
- **Suivi** : issues #13 (tablette) et #14 (cartes SIM).
