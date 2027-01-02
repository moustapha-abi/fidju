# FIDJU — Politique de confidentialité publiée sur fidju.sn

Équipe FIDJU, conformité et sécurité · projet du 29 octobre 2026, mis à jour le 30 octobre 2026 (décisions du product owner titulaire) · version publiée le 31 octobre 2026, modifiée le 31 octobre 2026 (note du chauffeur, ADR 0033) et le 13 novembre 2026 (numéro du client d'une commande par téléphone et suivi des courses non payées, ADR 0061) et le 2 janvier 2027 (§3.2, lien de partage du trajet, L1-RID-04, ADR 0097) · story L0-08 (issue #81), point M20 du dossier CDP

## À l'attention de l'équipe (ne fait pas partie du texte publié)

- **Statut** : version publiée le 31 octobre 2026. Elle applique la décision du product owner titulaire du 30 octobre 2026, postée dans la PR #92 : les passages tranchés sont intégrés, tous les autres passages entre crochets sont retirés et, si besoin, remplacés par une phrase générale exacte (liste ci-dessous). Le texte reste à faire relire par un juriste avant l'ouverture des apps au public. La revue qui accompagne ce texte est `revue-politique-site.md` (section 6 pour la version publiée, section 7 pour la modification de la note du chauffeur).
- **Adresse de publication** : `https://fidju.sn/confidentialite` (ADR 0026, 0029). C'est cette adresse qui sera donnée à Apple, à Google Play et à Wave.
- **Ce qui est publié** : tout ce qui suit le trait horizontal, sans ce bloc. **Aucun crochet ne doit rester dans la version mise en ligne.** Une information nouvelle (avis du juriste, choix d'un prestataire) entre dans le texte par une nouvelle PR `validation-humaine`, jamais entre crochets sur la page publiée.
- **Ce que décrit le texte** : le fonctionnement prévu des apps au lot 1 (backlog, ADR, registre). Il est à revérifier contre le code avant l'ouverture au public, puis à chaque lot (Orange Money, réservations et support au lot 2).
- **Sources** : `registre-traitements.md` (T1 à T11, et T12 pour le site), `dossier-cdp.md`, `information-chauffeurs.md`, dossier de conception (§4, §7, §8, §10), fiche `docs/backlog/actions/L0-H6-serveur-ovh.md`, ADR 0001, 0003, 0004, 0007, 0009, 0010, 0011, 0013, 0017, 0018 (avatar du chauffeur), 0019, 0020, 0021, 0022, 0024, 0026, 0027, 0029, 0030, 0032, 0033 (note du chauffeur montrée au passager, remplace l'ADR 0018 pour la note), 0048 (point 4 : `getRide` fermé à l'administrateur), 0061 (numéro du client au back-office et liste des courses non payées, décisions du 13 novembre 2026) ; code du cœur : `RideViews.PassengerSummary.of`, `RideReader.FLEET_RIDES_AUDIENCE`, `RideUnpaidQueries`.
- **Versions publiées** (la date affichée est celle de la dernière mise en ligne ; si une modification est publiée un autre jour que celui écrit ici, la date est corrigée dans ce fichier et dans `site/confidentialite.html` avant la fusion) :
  - 31 octobre 2026 : première version publiée (PR #92) ;
  - 31 octobre 2026 : note moyenne du chauffeur montrée au passager pendant la course (ADR 0033, décision du product owner titulaire du 31 octobre 2026) : §3.1 « Ce que vous voyez du chauffeur » et « La note du chauffeur », §3.3 ligne « Qualité de service », §4 nouvelle finalité, §5 « le passager ». Aucune autre phrase ne change ;
  - 31 octobre 2026 : arbitrages du product owner titulaire du 31 octobre 2026 sur la note du chauffeur (issue #58, ADR 0033) : §3.3 ligne « Qualité de service » (le chauffeur voit sa propre note, mise à jour une fois par jour ; au back-office, seuls le gestionnaire de flotte et l'administrateur la voient, pas l'opérateur ; aucun rôle dans l'attribution des courses), §7 ligne « Notes, commentaires et signalements » séparée en deux (notes et commentaires : 12 mois ; signalements : 12 mois après leur dépôt). Aucune autre phrase ne change ;
  - 13 novembre 2026 : décisions du product owner titulaire du 13 novembre 2026 (ADR 0061 ; issue #29, case C28). La phrase « Votre numéro n'est plus affiché à l'opérateur une fois la course payée ou annulée » ne correspondait pas au cœur : `RideViews.PassengerSummary.of` sert le nom et le numéro du client d'une commande par téléphone au back-office (opérateur, gestionnaire de flotte, support) quel que soit le statut, par `getRide`, `listRides` et `/topic/fleet/rides` ; la liste des courses non payées (`listUnpaidRides`) sert nom, numéro, départ et arrivée à ces trois rôles et à l'administrateur. Le titulaire a choisi de corriger le texte plutôt que de masquer le numéro. Même jour, 22 h 00 (ADR 0061, décision 9) : une course impayée sort de la liste des courses non payées 90 jours après sa fin et reste dans l'historique jusqu'à l'anonymisation à 12 mois (#322). Modifié : §3.2 « Commande par téléphone » (administrateur : jusqu'au paiement, 90 jours au plus), §4 nouvelle finalité (courses non payées, réclamations et litiges), §5 « Au sein de FIDJU » (courses vues par l'opérateur, le gestionnaire de flotte et le support ; suivi des courses non payées, 90 jours au plus), §7 ligne « Courses » (nom et numéro du client supprimés à 12 mois, avec le départ et l'arrivée) et nouvelle ligne « Suivi des courses non payées » (jusqu'au paiement, 90 jours au plus). Aucune autre phrase ne change. **Condition de publication** : cette version ne part en ligne qu'avec l'ADR 0061 fusionnée (PR #320). La sortie de la liste à 90 jours (L1-PAY-02) et l'anonymisation à 12 mois (#322) sont à livrer dans le cœur avant toute donnée réelle.
  - 2 janvier 2027 : partage du trajet (L1-RID-04, issue #822 ; décisions du product owner titulaire du 28 décembre 2026 ; contrat 3.36.0 et 3.41.0, `createRideShareLink`, `getSharedRide`, `SharedRideView` ; ADR 0097, point 3, qui relève la contradiction). La phrase « Le lien cesse de fonctionner à la fin de la course » ne correspondait plus aux décisions du 28 décembre 2026 : le lien vit 2 heures au plus depuis sa création et s'arrête au plus tard 15 minutes après le passage à `TERMINEE` ou `ANNULEE`, pendant lesquelles la page ne montre que le statut. Modifié : §3.2 « Lien de partage » seulement (envoi par SMS ou par une autre application, pas de compte pour le proche, contenu de la page selon `SharedRideView`, actualisation à la demande, lien ouvrable par toute personne qui le détient, durées, arrêt à la suppression du compte, aucun arrêt par le passager, numéro du proche non gardé, journaux techniques sans le jeton). Aucune autre phrase ne change. **Conditions** : la page du proche ne s'ouvre pas au public avant le masquage du jeton au frontal, contrôlé par `infra/recette/verifier.sh` (ADR 0097) ; les deux durées sont des réglages du cœur (`FIDJU_RIDE_SHARE_LINK_VALIDITY`, `FIDJU_RIDE_SHARE_LINK_AFTER_RIDE_END`) : toute autre valeur impose de modifier ce texte, le registre (T2) et la note d'information des chauffeurs. Le §3.1 (« français ou wolof ») et le §3.3 (positions hors service) restent à aligner sur les ADR 0057 et 0065, hors de cette modification ;
- **Cohérence** : toute modification de la note d'information des chauffeurs ou du registre qui touche une donnée, un destinataire, un pays ou une durée entraîne celle de ce texte, et inversement. Le texte de `site/confidentialite.html` est identique à celui-ci, hors mise en forme.

### Passages retirés le 30 octobre 2026, à rétablir après l'avis du juriste ou le choix du prestataire

Texte d'origine du projet du 30 octobre 2026, avec la personne qui doit trancher avant tout rétablissement. Un passage n'est rétabli qu'après sa vérification, par une PR `validation-humaine`.

| # | Où | Texte d'origine retiré | Remplacé par | Qui tranche |
| --- | --- | --- | --- | --- |
| X1 | §3.1, ligne « départ » | « [départ saisi sans autoriser la localisation : à confirmer] » | Rien. Aucune story ne le prévoit : L1-RID-01 dit « Le départ est ma position, modifiable sur la carte ». | Product owner (critère à ajouter à L1-RID-01 s'il le veut), puis conformité |
| X2 | §3.1, données ; §5, prestataires ; §6 | « [Les rapports de plantage de l'app : modèle de téléphone, version, déroulé technique de l'erreur, sans donnée de course ni numéro. Usage de Firebase Crashlytics à confirmer ; à retirer s'il n'est pas retenu.] » ; ligne « [Google (Firebase Crashlytics) : si l'usage est confirmé] / [Rapports de plantage des apps] / [Données techniques du plantage] / [Hors du Sénégal, pays à vérifier] » | Rien. Rien n'est décidé (décision du 30 octobre 2026). | Architecte (choix technique), product owner (validation). À rétablir **avant** toute version d'app qui intègre un outil de rapports de plantage. |
| X3 | §3.1, « Votre position » | « [Comportement à confirmer à l'implémentation, …] » | Rien. L'autorisation « pendant l'utilisation de l'app » est intégrée (décision du 30 octobre 2026). | Architecte, à la vérification contre le code de l'app passager |
| X4 | §3.1, « Ce que voit le chauffeur » | « [Fonctionnement à confirmer après l'essai sur une tablette réelle.] » | Rien. Le texte suit l'ADR 0019. | Architecte, après l'essai sur tablette réelle (ADR 0019). Si l'essai échoue, nouvelle ADR et texte corrigé. |
| X5 | §3.1, « Ce que vous voyez du chauffeur » | « [et sa photo, si elle est retenue] » | Rien. La photo montrée au passager est une question ouverte de L1-DRV-03, pas un critère du lot 1. La photo du dossier chauffeur (§3.3) reste. | Product owner |
| X6 | §3.3, dossier du chauffeur | « [À mettre à jour si une nouvelle décision retire la copie de la pièce d'identité.] » | Rien. Note de suivi. | Juriste (copie de la pièce d'identité), product owner |
| X7 | §4, tableau | Colonne « Base légale [à vérifier par le juriste au regard de la loi n° 2008-12] » : compte et connexion, « Exécution des conditions d'utilisation du service (passagers) ; contrat de travail (chauffeurs) » ; course, « Exécution du contrat de transport » ; paiement, « Exécution du contrat de transport ; obligations comptables de Kanuuren SUARL » ; informations de course, « Exécution du contrat de transport » ; secours, « Sécurité des personnes ; exécution du contrat de transport » ; qualité, « Exécution du contrat de transport ; contrat de travail » ; gestion des chauffeurs, « Contrat de travail ; obligations de l'employeur » ; géolocalisation en service, « Contrat de travail ; exécution du contrat de transport » ; positions hors service, « Protection des véhicules et des recettes de l'employeur » ; sécurité de la plateforme, « Obligation de sécurité du responsable de traitement » | Un paragraphe de principe : service, obligations légales, sécurité | Juriste |
| X8 | §4, après le tableau | « Le consentement des chauffeurs n'est pas la base de la géolocalisation des tricycles : dans une relation de travail, il ne serait pas libre. » | « Les chauffeurs sont informés par écrit de la géolocalisation des tricycles avant le démarrage. » | Juriste |
| X9 | §5, OVHcloud | Lieu « France [Gravelines pour les serveurs, Strasbourg pour la copie de sauvegarde : à confirmer à la commande de production] » | « en France » | Product owner, à la commande du serveur de production ; devops |
| X10 | §5, Wave | Lieu « [À vérifier dans le contrat marchand] » | Rien (colonne « Lieu » supprimée) ; §6 dit que les prestataires peuvent traiter hors du Sénégal | Product owner, d'après le contrat marchand Wave ; même chose pour Orange Money (ADR 0032) |
| X11 | §5, SMS | « Prestataire d'envoi de SMS [en cours de désignation] », lieu « [À préciser après le choix du prestataire] » | « Fournisseur d'envoi de SMS » | Product owner, au choix du fournisseur (L0-H9, #18) |
| X12 | §5, notifications | Lieu « Hors du Sénégal [pays à vérifier] » | Rien (colonne supprimée) ; §6 général | Architecte (conditions de Google et d'Apple), conformité |
| X13 | §5, gestion des tablettes | Ligne « [Fournisseur de gestion des tablettes : à désigner] / Mode kiosque, mises à jour, verrouillage et effacement à distance des tablettes / Identifiants de la tablette / [À préciser] » | Rien | Product owner, au choix du fournisseur (L0-H4, #13) ; devops. À rétablir **avant** la mise en service des tablettes s'il y a un fournisseur. |
| X14 | §5, opérateurs de paiement | « [Qualification exacte de leur rôle : à confirmer par le juriste.] » | Rien | Juriste |
| X15 | §5 | « [Autorités et secours : transmission en cas d'alerte de sécurité, ou sur demande d'une autorité habilitée, dans les cas prévus par la loi. Procédure à écrire et formulation à valider par le juriste.] » | Rien. La finalité « porter secours lors d'une alerte » reste au §4. | Juriste ; procédure écrite par le product owner |
| X16 | §6 | « les notifications par Google [pays à vérifier], les SMS par notre prestataire d'envoi [pays à préciser], les journaux de visite du site par GitHub (section 11) » | Phrase générale : traitements possibles hors du Sénégal par les prestataires nommés par catégorie, soumis aux règles de la loi n° 2008-12 | Product owner (choix du fournisseur SMS), architecte (Google, Apple) |
| X17 | §6 | « [Ces transferts hors du Sénégal sont déclarés à la CDP [ou autorisés par elle] : référence à compléter après le dépôt. Ne rien publier sur ce point avant le dépôt.] » | Rien | Product owner, après le dépôt à la CDP et le récépissé ; juriste |
| X18 | §7, pièces comptables | « Durée légale de conservation des pièces comptables [à confirmer par le comptable] » | « Durée légale de conservation des pièces comptables » | Comptable de Kanuuren SUARL |
| X19 | §7, dossier du chauffeur | « après le départ : [durée à fixer par le juriste] » | « après son départ, pendant une durée limitée au besoin, puis suppression » | Juriste |
| X20 | §8 | « [Les copies des pièces du dossier chauffeur et les sauvegardes sont chiffrées : à confirmer à l'implémentation.] » | Rien (critère de L1-DRV-03 pour les pièces ; fiche L0-H6 pour les sauvegardes) | Architecte (pièces), devops (sauvegardes), à l'implémentation |
| X21 | §8, tablettes (passage sans crochet) | « et peuvent être bloquées ou effacées à distance en cas de vol » | Rien : ce blocage dépend du fournisseur de gestion des tablettes, non choisi (X13) | Product owner, devops, avec X13 |
| X22 | §9 | « [liste et délais à vérifier par le juriste] » | Rien. La liste des droits, introduite par « notamment », reste. | Juriste |
| X23 | §9, chauffeurs | « vous adresser à [nom ou fonction du contact désigné] ou » | « vous pouvez aussi venir en parler au dépôt » | Product owner (contact désigné chez Kanuuren SUARL) |
| X24 | §9 | « Nous répondons dans un délai de [délai à vérifier]. » | Rien | Juriste |
| X25 | §10 | « autorité sénégalaise chargée de la protection des données personnelles, à Dakar [coordonnées et site officiel à vérifier] » | « autorité de contrôle du Sénégal, www.cdp.sn » (décision du 30 octobre 2026). Adresse postale et téléphone non publiés : non vérifiés. | Juriste, conformité (vérification à la source) |
| X26 | §11, GitHub | « GitHub, Inc. [États-Unis : à vérifier] » ; « Comme tout hébergeur, GitHub enregistre … pour la sécurité et le bon fonctionnement de son service, selon sa propre déclaration de confidentialité [à vérifier, avec la durée de conservation de ces journaux] » ; « traités hors du Sénégal et hors d'Europe » ; « [FIDJU n'a pas accès à ces journaux : à confirmer.] » | GitHub, Inc., sans pays ; journaux et adresse IP « selon ses propres règles de confidentialité » ; « peuvent être traités hors du Sénégal » | Devops (accès de FIDJU aux journaux), juriste (qualification de GitHub, M24), conformité (déclaration de GitHub) |
| X27 | §11, messagerie | « [Hébergeur de la messagerie de fidju.sn et durée de conservation des messages : à préciser.] » | Redirection gérée chez OVHcloud vers les boîtes de l'exploitant et d'ABI (décision du 30 octobre 2026). Aucune durée. | Product owner (durée de conservation des messages, hébergeurs des boîtes de destination) |

Passages tranchés le 30 octobre 2026 et intégrés : date de mise en ligne (31 octobre 2026), nom d'affichage seul, Orange Money « quand il sera proposé » (ADR 0032), autorisation de localisation « pendant l'utilisation de l'app », lien de partage coupé à la fin de la course et numéro du proche non gardé, numéro de téléphone du chauffeur, Apple pour les notifications des iPhone, CDP et site www.cdp.sn, messagerie de `contact@fidju.sn`, information dans l'app en cas de changement important.

---

# Politique de confidentialité de FIDJU

Applications FIDJU (passager et chauffeur) et site fidju.sn

Dernière mise à jour : 2 janvier 2027

## En bref

- FIDJU est un service de transport en tricycle à Ziguinchor, exploité par Kanuuren SUARL.
- Nous utilisons vos données pour vous transporter, vous faire payer la course, assurer votre sécurité et faire fonctionner le service. Rien de plus.
- Votre position est utilisée au moment où vous commandez, annulez ou demandez de l'aide. L'app passager ne vous suit pas en continu.
- Les positions des tricycles sont celles de la tablette fixée au tricycle, jamais celles du téléphone personnel d'un chauffeur.
- Nous ne gardons aucune donnée de carte bancaire ni de compte Wave ou Orange Money.
- Les données de la plateforme sont hébergées en France, par OVHcloud.
- Vous pouvez nous écrire à **contact@fidju.sn** pour toute question ou pour exercer vos droits.

## 1. Qui est responsable de vos données

Le responsable du traitement de vos données est l'exploitant de FIDJU :

**Kanuuren SUARL**
Quartier Santhiaba, lot n° 51, Ziguinchor, Sénégal
NINEA 013380093 · RCCM SN.ZGR.2026.B.2253
Contact : contact@fidju.sn

La plateforme FIDJU a été conçue par la société **Africa Blue Interaction SARL** (ABI), à Dakar. ABI en assure la maintenance et l'exploitation technique pour le compte de Kanuuren SUARL, comme sous-traitant : elle n'utilise pas vos données pour son propre compte.

## 2. À qui s'adresse cette politique

- aux **passagers** qui utilisent l'application FIDJU sur Android ou sur iPhone ;
- aux personnes qui **commandent une course par téléphone** auprès de l'opérateur FIDJU, et à celles qui **reçoivent un lien de partage de trajet** ;
- aux **chauffeurs** de FIDJU, qui utilisent l'application chauffeur sur la tablette du tricycle. Les chauffeurs reçoivent aussi, avant leur premier service, une note d'information écrite qui détaille ce qui les concerne ;
- aux **visiteurs du site fidju.sn** (section 11).

Le service FIDJU est réservé aux personnes de 18 ans et plus.

## 3. Les données que nous utilisons

### 3.1 Application passager

| Données | D'où elles viennent |
| --- | --- |
| Votre numéro de téléphone, qui sert à vous connecter par un code reçu par SMS | Vous |
| Un nom d'affichage (prénom ou nom, facultatif) et votre langue (français ou wolof) | Vous |
| Votre point de départ et votre destination. Le départ est proposé à partir de la position de votre téléphone ; vous pouvez le modifier | Vous, votre téléphone |
| Votre course : heure de chaque étape, prix annoncé, réduction d'un code promotionnel, mode de paiement choisi, chauffeur et tricycle | Le service |
| Les positions du tricycle pendant votre course, qui montrent son trajet | La tablette du tricycle |
| Votre paiement : montant, mode (Wave, espèces, et Orange Money quand il sera proposé), référence de la transaction, statut, reçu, remboursement éventuel | Vous, l'opérateur de paiement, le service |
| Les notes et commentaires que vous donnez ou recevez après une course, et les problèmes que vous signalez | Vous, le chauffeur |
| Vos alertes de sécurité : course, position au moment de l'alerte, positions du tricycle pendant l'alerte, suite donnée | Vous, la tablette, l'opérateur |
| Les informations nécessaires aux notifications : identifiant de l'installation de l'app, jeton de notification, type de téléphone, version de l'app | Votre téléphone |

**Votre position.** L'app vous demande l'accès à la localisation de votre téléphone pendant l'utilisation de l'app seulement. Elle n'envoie votre position qu'à trois moments : quand vous commandez (pour fixer le point de départ), quand vous annulez une course et quand vous déclenchez une alerte. Elle ne vous suit pas en continu.

**Ce que voit le chauffeur.** Pendant votre course, le chauffeur voit votre nom d'affichage, votre départ et votre arrivée. Votre numéro de téléphone n'est pas affiché sur la tablette : l'appel entre vous et le chauffeur est lancé depuis l'application, et le journal d'appels de la tablette est effacé à la fin de chaque course. Votre numéro n'est transmis à la tablette que de l'acceptation de la course jusqu'à l'arrivée du tricycle au point de départ.

**Ce que vous voyez du chauffeur.** Pendant votre course, vous voyez la position du tricycle, le prénom du chauffeur et le tricycle. Vous ne voyez pas son nom de famille.

**La note du chauffeur.** Pendant votre course, de l'acceptation jusqu'à l'arrivée, vous voyez aussi la note moyenne du chauffeur, par exemple « 4,8 ★ ». C'est la moyenne des notes que les passagers lui ont données au cours des 12 derniers mois. Elle n'est affichée qu'à partir de 5 notes : en dessous, vous voyez « Nouveau chauffeur ». Elle sert à vous informer. Vous ne voyez ni le nombre de notes du chauffeur, ni les commentaires des passagers.

**Cartes et adresses.** Les cartes, la recherche d'adresses et le calcul des itinéraires fonctionnent sur les serveurs de FIDJU. Votre position n'est envoyée à aucun service de cartographie extérieur.

### 3.2 Commande par téléphone et lien de partage

- **Commande par téléphone** : l'opérateur enregistre votre numéro, votre nom si vous le donnez, votre départ et votre arrivée. Vous recevez par SMS le suivi de la course et le reçu. Votre nom et votre numéro restent visibles du personnel de FIDJU au back-office après la course, y compris une fois la course payée ou annulée : de l'opérateur, du gestionnaire de flotte et du support, pour suivre la course, relancer un paiement et traiter une réclamation ou un litige ; de l'administrateur aussi, pour une course terminée qui reste à payer, jusqu'au paiement, et au plus 90 jours après la fin de la course (section 5). Ils sont gardés avec la course pendant 12 mois (section 7).
- **Lien de partage** : tant que votre course n'est pas terminée, vous pouvez la faire suivre par un proche. FIDJU lui envoie un lien par SMS, au numéro que vous saisissez ; vous pouvez aussi envoyer ce lien vous-même, avec l'application de votre choix, qui le transmet selon ses propres règles. Le proche n'a besoin ni de compte ni d'application.

  La page du lien montre l'état de la course et, dès qu'un chauffeur est attribué, son prénom, le tricycle (numéro et plaque) et sa dernière position connue, avec l'heure du relevé : pendant le trajet, cette position est aussi la vôtre. La page ne se met à jour que quand le proche l'actualise. Elle n'affiche jamais votre nom, votre numéro, votre départ, votre destination ni le prix.

  Toute personne qui a le lien peut ouvrir la page : envoyez-le seulement à une personne de confiance. Le lien fonctionne 2 heures au plus après sa création. Après la fin ou l'annulation de la course, la page n'affiche plus que « Course terminée » ou « Course annulée », puis le lien cesse de fonctionner, au plus tard 15 minutes après. Il cesse aussi si vous demandez la suppression de votre compte. Vous ne pouvez pas arrêter un partage plus tôt.

  Le numéro du proche n'est pas gardé après l'envoi : seul le journal des SMS en garde une forme masquée (section 7). Quand le proche ouvre la page, nos serveurs enregistrent des journaux techniques, dont son adresse IP, sans le code du lien (section 7).

### 3.3 Application chauffeur et tablette du tricycle

Chaque tricycle FIDJU porte une tablette fixée, avec sa carte SIM. Elle fait tourner l'application chauffeur et donne la position du tricycle. **Le téléphone personnel du chauffeur n'est jamais suivi** : FIDJU ne lui demande d'installer aucune application.

| Données | Détail |
| --- | --- |
| Identité et connexion | Nom, prénom, matricule, qui sert d'identifiant de connexion, numéro de téléphone, langue. Le mot de passe n'est ni affiché ni enregistré en clair. |
| Dossier du chauffeur | Permis de conduire (numéro, dates, copie), pièce d'identité (numéro, dates, copie), photo. |
| Activité | Planning, prises et fins de service, tricycle utilisé, kilométrage saisi, courses réalisées. |
| Encaissements | Paiements en espèces encaissés, écarts déclarés, remise de caisse en fin de service. |
| Qualité de service | Notes et commentaires des passagers. Pendant la course, le passager voit la note moyenne du chauffeur sur les 12 derniers mois, à partir de 5 notes, sans le nombre de notes ni les commentaires. Le chauffeur voit sa propre note, mise à jour une fois par jour. Au back-office, seuls le gestionnaire de flotte et l'administrateur la voient : l'opérateur ne la voit pas. La note ne joue aucun rôle dans l'attribution des courses. |
| Alertes de sécurité | Alertes déclenchées depuis la tablette. |
| Tablette | Identifiants de la tablette et de sa carte SIM. |
| Positions du tricycle | Voir ci-dessous. |

**Pendant le service** du chauffeur, la tablette envoie souvent la position du tricycle, avec l'heure, la vitesse, la direction et la précision du GPS. Ces positions servent à proposer les courses au tricycle le plus proche, à montrer au passager l'arrivée du tricycle pendant sa course, à superviser la flotte, à prévenir le gestionnaire si la tablette ne donne plus de nouvelles ou si le tricycle sort de la zone de service, et à porter secours en cas d'alerte.

**Hors service, pendant les heures d'ouverture de FIDJU**, la tablette envoie une position espacée, sous sa propre identité, sans chauffeur connecté. Ces positions ne sont pas affichées sur la carte. Elles servent seulement à prévenir le gestionnaire de flotte si le tricycle se déplace, pour protéger le véhicule et les recettes.

**En dehors des heures d'ouverture**, quand aucun service n'est ouvert, la tablette n'envoie aucune position.

La vitesse n'est pas utilisée pour noter la conduite des chauffeurs.

La collecte hors service n'est activée qu'après l'information écrite de chaque chauffeur.

### 3.4 Le back-office

Le personnel de FIDJU (opérateurs, gestionnaires de flotte, support, administrateurs) travaille sur un outil interne, le back-office, qui n'est pas ouvert au public. Chacun n'y voit que ce dont il a besoin pour son rôle (section 5).

## 4. Pourquoi nous utilisons ces données

| Finalité | Personnes |
| --- | --- |
| Créer votre compte et vous connecter | Passagers, chauffeurs |
| Commander, attribuer et suivre une course, tenir l'historique « Mes courses » | Passagers, clients par téléphone |
| Encaisser le prix, émettre le reçu, rembourser | Passagers, clients par téléphone, chauffeurs |
| Suivre les courses terminées et non payées, relancer le paiement, traiter les réclamations et les litiges | Passagers, clients par téléphone |
| Vous informer des étapes de la course, par notification ou par SMS | Passagers, clients par téléphone |
| Porter secours lors d'une alerte | Passagers, chauffeurs |
| Suivre la qualité du service (notes, signalements) | Passagers, chauffeurs |
| Informer le passager de la note moyenne de son chauffeur pendant la course | Chauffeurs ; passagers qui les notent |
| Gérer les chauffeurs : permis valide, planning, services, remise de caisse | Chauffeurs |
| Géolocaliser les tricycles en service | Chauffeurs ; passagers pendant la course |
| Repérer un déplacement du tricycle hors service, pendant les heures d'ouverture | Chauffeurs |
| Assurer la sécurité de la plateforme : journaux techniques, journal des actions sensibles, sauvegardes | Toutes les personnes |

Nous utilisons ces données parce qu'elles sont nécessaires pour fournir le service que vous demandez et, pour les chauffeurs, pour leur travail de salarié de Kanuuren SUARL ; pour respecter nos obligations légales, comptables notamment ; et pour assurer la sécurité des personnes, des tricycles et de la plateforme.

Les chauffeurs sont informés par écrit de la géolocalisation des tricycles avant le démarrage.

Messages promotionnels, par exemple un code promotionnel envoyé par SMS : ils ne vous sont envoyés qu'avec votre accord préalable.

FIDJU ne vend pas vos données.

## 5. Qui reçoit vos données

### Au sein de FIDJU

Chacun ne voit que ce dont il a besoin :

- **le passager** : ses courses, ses paiements et ses reçus ; la position du tricycle et la note moyenne du chauffeur pendant sa course ;
- **le chauffeur** : pendant la course, le nom d'affichage du passager, le départ et l'arrivée ; son planning, ses encaissements et ses remises de caisse ;
- **l'opérateur** : les courses, en cours et passées, avec le départ et l'arrivée et, pour une commande par téléphone, le nom et le numéro du client, quel que soit l'état de la course ; les tricycles en service sur la carte, les alertes de sécurité ;
- **le gestionnaire de flotte** : les courses, comme l'opérateur ; les tricycles en service, les alertes de la flotte, le dossier et l'activité des chauffeurs, les remises de caisse ;
- **le support et l'administrateur** : l'assistance aux utilisateurs, les remboursements, la gestion des comptes ; le support voit aussi les courses, comme l'opérateur ;
- **le suivi des courses non payées** : l'opérateur, le gestionnaire de flotte, le support et l'administrateur voient les courses terminées qui restent à payer, avec le départ et l'arrivée et, pour une commande par téléphone, le nom et le numéro du client, jusqu'au paiement, et au plus 90 jours après la fin de la course ; la course reste ensuite dans l'historique (section 7). Ce suivi sert à relancer le paiement et à traiter les litiges. L'accès du support à cette liste est enregistré dans un journal ;
- **le comptable** de Kanuuren SUARL : les reçus, encaissements, remboursements et remises de caisse.

Les consultations sensibles (trajets d'un passager, dossier d'un chauffeur) sont enregistrées dans un journal.

### Nos prestataires

| Prestataire | Ce qu'il fait | Données reçues |
| --- | --- | --- |
| Africa Blue Interaction SARL (ABI) | Maintenance et exploitation technique de la plateforme, à distance depuis le Sénégal | Accès technique, limité aux besoins de maintenance et aux incidents |
| OVHcloud | Hébergement des serveurs et des sauvegardes, en France | Toutes les données de la plateforme |
| Wave, et Orange Money quand il sera proposé | Paiement mobile de la course | Montant et référence de la course ; FIDJU reçoit en retour la référence et le statut de la transaction |
| Fournisseur d'envoi de SMS | Envoi des codes de connexion, des SMS de course, des reçus et des liens de partage | Numéro de téléphone et texte du message |
| Google (Firebase Cloud Messaging) et Apple, pour les iPhone | Envoi des notifications des apps | Identifiant de l'installation, jeton de notification, texte de la notification, sans adresse ni numéro |

Wave, et Orange Money quand il sera proposé, traitent aussi vos données pour leurs propres opérations de paiement, selon leurs propres conditions. L'opérateur télécom de la carte SIM des tablettes traite les données de connexion qui relèvent de son métier d'opérateur.

## 6. Où sont vos données

Les données de la plateforme FIDJU sont hébergées par OVHcloud, sur des serveurs situés **en France**. Il n'existait pas d'offre de cet hébergeur au Sénégal au lancement du service. Un transfert vers une région africaine reste possible plus tard ; cette politique sera alors mise à jour.

Nos autres prestataires peuvent traiter certaines données hors du Sénégal, dans les pays où ils exercent leur activité : les opérateurs de paiement, le fournisseur d'envoi de SMS, Google et Apple pour les notifications, et GitHub pour les journaux de visite du site (section 11). Ces transferts sont soumis aux règles que la loi n° 2008-12 fixe pour les transferts de données hors du Sénégal.

## 7. Combien de temps nous les gardons

| Données | Durée |
| --- | --- |
| Positions du tricycle pendant le service | 3 mois ; ensuite, elles ne subsistent que sous forme de statistiques, sans identifiant de chauffeur ni de tricycle |
| Positions liées à une course | Aussi longtemps que la course |
| Positions du tricycle hors service | 7 jours ; si elles ont déclenché une alerte de déplacement, 30 jours après la fermeture de l'alerte |
| Compte passager | Jusqu'à sa suppression, ou 24 mois sans connexion |
| Courses | 12 mois ; ensuite, le départ et l'arrivée sont supprimés ou arrondis au quartier, et le nom et le numéro du client d'une commande par téléphone sont supprimés |
| Suivi des courses non payées | Jusqu'au paiement, et 90 jours au plus après la fin de la course |
| Reçus, paiements, remboursements, remises de caisse | Durée légale de conservation des pièces comptables, sans départ ni arrivée |
| Notes et commentaires | 12 mois |
| Signalements | 12 mois après leur dépôt |
| Alertes de sécurité | 12 mois après leur clôture |
| Dossier du chauffeur | Pendant l'emploi ; après son départ, pendant une durée limitée au besoin, puis suppression. Une pièce remplacée est supprimée dans les 30 jours |
| Journal des SMS et notifications | 3 mois, numéro masqué, sans le texte du message |
| Journaux techniques | 30 jours |
| Sauvegardes | 30 jours glissants |

Passé ces durées, les données sont supprimées automatiquement ou rendues anonymes. Une donnée supprimée reste dans les sauvegardes jusqu'à la fin de leur rotation, puis disparaît à son tour.

## 8. Comment nous protégeons vos données

- Les échanges entre les apps, la tablette et les serveurs sont chiffrés.
- Chaque personne n'accède qu'aux données dont son rôle a besoin. Le personnel de FIDJU se connecte au back-office avec un mot de passe et un second facteur d'authentification.
- Les actions sensibles (remboursements, validations de caisse, consultation des trajets d'un passager ou du dossier d'un chauffeur) sont enregistrées dans un journal.
- Les journaux techniques ne contiennent ni numéro de téléphone complet, ni code de connexion, ni mot de passe.
- Les tablettes sont verrouillées sur l'application FIDJU.
- Aucune donnée de carte bancaire ni de compte Wave ou Orange Money n'est conservée : seulement la référence de la transaction.
- Les environnements de test n'utilisent que des données fictives.

## 9. Vos droits

La loi sénégalaise n° 2008-12 du 25 janvier 2008 sur la protection des données à caractère personnel vous donne des droits sur les données qui vous concernent. Vous pouvez notamment :

- être informé de l'usage de vos données (c'est l'objet de cette politique) ;
- demander à accéder à vos données ;
- demander la correction d'une donnée inexacte ;
- demander la suppression de vos données, sauf celles que la loi nous oblige à garder (pièces comptables, par exemple) ;
- vous opposer, pour des motifs légitimes, à l'usage de vos données.

**Comment faire** :

- écrivez à **contact@fidju.sn**, ou par courrier à Kanuuren SUARL, quartier Santhiaba, lot n° 51, Ziguinchor, Sénégal ;
- **passagers** : vous pouvez aussi supprimer votre compte depuis l'application, avec le bouton « Supprimer mon compte », ou en faire la demande depuis la page prévue à cet effet sur le site fidju.sn. Tant que ces deux moyens ne sont pas en service, écrivez à contact@fidju.sn. La suppression efface votre compte ; les pièces comptables (reçus, paiements, remboursements) sont gardées pendant la durée légale, sans départ ni arrivée (section 7) ;
- **chauffeurs** : vous pouvez aussi venir en parler au dépôt.

Pour protéger vos données, nous pouvons vous demander de confirmer que la demande vient bien de vous, sans vous demander plus d'informations que nécessaire.

## 10. Réclamation auprès de la CDP

Si vous estimez que vos droits ne sont pas respectés, vous pouvez saisir la **Commission de Protection des Données Personnelles (CDP)**, autorité de contrôle du Sénégal, www.cdp.sn. Nous vous invitons à nous écrire d'abord : nous ferons notre possible pour répondre à votre demande.

## 11. Le site fidju.sn

- Le site fidju.sn présente le service et publie cette politique. Il ne demande aucune donnée : pas de formulaire, pas de compte.
- Il ne dépose **aucun cookie** et n'utilise **aucun traceur** ni outil de mesure d'audience. Il ne charge ni police, ni script, ni image depuis un autre site.
- Il est hébergé par **GitHub Pages**, un service de la société GitHub, Inc. En tant qu'hébergeur, GitHub enregistre des journaux techniques des visites, dont l'adresse IP du visiteur, selon ses propres règles de confidentialité. Ces journaux peuvent être traités hors du Sénégal.
- Si vous nous écrivez à contact@fidju.sn, nous utilisons votre adresse et votre message seulement pour vous répondre. Les messages adressés à contact@fidju.sn sont reçus par une redirection gérée chez OVHcloud vers les boîtes de Kanuuren SUARL, l'exploitant, et d'ABI, son sous-traitant.

## 12. Modifications de cette politique

Nous mettons cette politique à jour quand le service change : nouvelle fonction, nouveau prestataire, nouveau lieu d'hébergement, nouvelle durée de conservation. La date de dernière mise à jour figure en haut de la page. En cas de changement important, les utilisateurs des apps en sont informés dans l'application.

## 13. Nous contacter

Kanuuren SUARL, exploitant de FIDJU
Quartier Santhiaba, lot n° 51, Ziguinchor, Sénégal
contact@fidju.sn
