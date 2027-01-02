# FIDJU — Note d'information des chauffeurs sur la géolocalisation

Équipe FIDJU, conformité et sécurité · brouillon du 23 octobre 2026, mis à jour le 31 octobre 2026 (note moyenne montrée aux passagers, ADR 0033 ; arbitrages du même jour, #58) et le 5 novembre 2026 (tricycle hors service affiché à la dernière position de son dernier service ; suivi en direct par le support et l'administrateur ; arbitrage du product owner titulaire, #123, ADR 0043) et le 22 novembre 2026 (positions hors service suspendues pendant le pilote, nouveau rappel « Hors service », planning et dossier reportés, propositions de course ; ADR 0064 et 0065, #358) et le 2 janvier 2027 (ce que voit le proche d'un passager qui partage son trajet ; L1-RID-04, #822, ADR 0097) · story L0-07 (issue #62)

## Historique des versions

| Date | Changement |
| --- | --- |
| 23 octobre 2026 | Premier brouillon. |
| 31 octobre 2026 | Note moyenne montrée aux passagers (ADR 0033) et arbitrages du même jour (#58). |
| 5 novembre 2026 | Arbitrage du product owner titulaire du 5 novembre 2026 au soir (#123, ADR 0043) : un tricycle hors service reste sur la carte « Flotte en direct », grisé, à la dernière position de son dernier service, avec l'heure de cette position ; le support et l'administrateur voient, comme l'opérateur et le gestionnaire de flotte, la position des tricycles en service. Sections 2, 3 et 5 modifiées. |
| 22 novembre 2026 | ADR 0064 et 0065, décision du product owner titulaire du 21 novembre 2026 sur les propositions de course (#358, PR #384) : pendant le pilote, aucune position n'est envoyée hors service, et l'alerte de circulation hors service est reportée ; nouveau texte du rappel « Hors service » de l'écran de connexion ; planning sur la tablette et prise de service hors planning retirés tant qu'ils sont reportés ; durées de conservation des positions reprises de l'ADR 0022 ; ajout des propositions de course (refus possible, conservation 3 mois, aucune évaluation individuelle) ; pièces des chauffeurs tenues hors plateforme selon une consigne écrite. Sections 1 à 8 modifiées. |
| 2 janvier 2027 | Partage du trajet par le passager (L1-RID-04, issue #822 ; décisions du product owner titulaire du 28 décembre 2026 ; contrat 3.36.0, `getSharedRide`, `SharedRideView` ; ADR 0097) : le proche qui reçoit le lien voit votre prénom, le tricycle et sa dernière position pendant la course, 2 heures au plus. Sections 2, 5 et 7 modifiées. |

## À l'attention de l'équipe (ne fait pas partie de la note remise)

- **Statut** : brouillon. À valider par le product owner titulaire et relire par un juriste avant toute remise. Les passages entre crochets `[…]` attendent une décision ou une information ; ils renvoient à leur issue.
- **Quand la remettre** : à chaque chauffeur, contre accusé de réception, avant son premier service réel. Aussi avant tout test sur le terrain avec un vrai chauffeur. La collecte hors service est suspendue pendant le pilote (ADR 0065) : si une nouvelle décision la reprend avec l'alerte de circulation hors service, une nouvelle version de cette note est remise à chaque chauffeur **avant** sa reprise (ADR 0065, point 1).
- **Comment** : document écrit, en français et en wolof, accompagné d'une présentation orale en wolof par une personne de FIDJU, avec un temps pour les questions (revue de la PR #54, R27). Le besoin en diola ou en mandinka est à vérifier sur le terrain (ADR 0002) : prévoir au moins une explication orale dans la langue du chauffeur.
- **Version wolof** : emplacement prévu `docs/conformite/information-chauffeurs-wo.md`. Elle n'est pas rédigée ici : elle doit être traduite à partir de la version française validée, puis relue par un locuteur natif, idéalement de Ziguinchor. La traduction suit la version française ; toute modification de la note française entraîne celle de la version wolof.
- **Sources** : ADR 0001, 0003, 0010, 0011, 0012, 0013, 0022, 0033, 0043, 0053, 0056, 0058, 0059, 0061, 0064, 0065 ; dossier de conception, sections 2 et 8 ; L1-TRK-01, L1-TRK-03, L1-DSP-01, L1-DRV-01 à L1-DRV-04, L1-RID-04, L1-SAF-01, L1-SAF-02 ; issues #17, #23 (rappel C27), #24, #25, #34, #56, #58, #123, #358, #822 ; ADR 0097 ; contrat, `getSharedRide` et `SharedRideView` ; `registre-traitements.md` (T3, T4, T5, T8).
- **Version du 22 novembre 2026 (ADR 0064 et 0065)** :
  - retirés tant que leurs stories sont reportées après le 22 décembre 2026 : la collecte hors service et l'alerte de circulation hors service (ancienne section 3, ADR 0011), le planning affiché sur la tablette, l'alerte de prise de service hors planning et l'alerte avant l'expiration du permis (section 6). À rétablir dans une nouvelle version, remise avant leur mise en service ;
  - le dossier chauffeur (permis, pièce d'identité, photo) n'est pas dans la plateforme pendant le pilote : le gestionnaire le tient hors plateforme, selon `consigne-pieces-chauffeurs.md` (ADR 0065, point 3). La section 6 le dit ;
  - propositions de course (section 2) : le bouton de refus et la réponse du chauffeur viennent avec la partie 4b de L1-DSP-01 (#358), pas encore livrée ; vérifier avant la remise que le texte décrit l'écran réel. La phrase « elles ne servent pas à évaluer votre travail » reprend la décision du 21 novembre 2026 (Q4 = A : l'historique des refus et des expirations ne sert qu'à l'exploitation et au réglage). [Engagement à confirmer par l'employeur avant la remise.] Si un motif de refus devait être conservé (champ libre du contrat), la note serait à compléter (#358) ;
  - vocabulaire : le rappel de l'écran de connexion dit « le téléphone » (ADR 0058, 0059 et 0065) ; le reste de la note dit encore « tablette ». La note précise, en section 3, que les deux mots désignent le même appareil. Passage de toute la note à « téléphone », mot des textes montrés au chauffeur (ADR 0058) : recommandé avant la remise, en veillant à ne pas confondre avec le téléphone personnel du chauffeur ;
  - si une version antérieure a déjà été remise à un chauffeur, la conformité recommande de lui remettre celle-ci, avec ses changements expliqués oralement, contre un nouvel accusé de réception.
- **Version du 2 janvier 2027 (partage du trajet)** : le proche d'un passager, et toute personne qui détient le lien, est un nouveau destinataire de la position du tricycle, du prénom du chauffeur et du tricycle. Ce que la note en dit suit `SharedRideView` et rien d'autre : l'identifiant interne du véhicule, présent dans la réponse mais jamais affiché (question 138 de `docs/api/README.md`), n'y est pas décrit. **Aucun lien réel avant la remise de cette version** à chaque chauffeur, contre accusé de réception ; un chauffeur qui a reçu une version antérieure la reçoit de nouveau, avec ce changement expliqué oralement. Si la durée du lien (2 heures) ou le délai après la fin de la course (15 minutes) change (`FIDJU_RIDE_SHARE_LINK_VALIDITY`, `FIDJU_RIDE_SHARE_LINK_AFTER_RIDE_END`), les sections 2 et 7 changent avec le registre et la politique.
- **Accusé de réception, pas consentement** : le chauffeur signe qu'il a reçu et compris la note. On ne lui demande pas son accord, qui ne serait pas libre dans une relation de travail (à vérifier par le juriste).
- **Note moyenne montrée aux passagers (ADR 0033)** : c'est l'évaluation d'un salarié, montrée à chaque passager. La section 6 en donne la finalité, le seuil, la période de calcul, ce qui n'est jamais montré et la durée de conservation. Elle suit aussi les arbitrages du product owner titulaire du 31 octobre 2026 (dernier commentaire de #58) : au back-office, seuls le gestionnaire de flotte et l'administrateur voient la note, qui ne sert pas à l'attribution des courses ; le chauffeur voit sa propre note, recalculée une fois par nuit. Restent entre crochets l'usage des notes par l'employeur et le traitement d'une note abusive (#58). **La note ne doit pas être affichée aux passagers avant que chaque chauffeur concerné ait reçu cette note d'information**, contre accusé de réception. Les valeurs du seuil (5 notes) et de la période (12 mois) sont celles de l'ADR 0033 et de la politique de confidentialité publiée ; si elles changent, cette note, la politique et le registre changent avec eux.
- **Version du 5 novembre 2026 (ADR 0043)** : si cette note a déjà été remise à un chauffeur, même lors d'un test sur le terrain, **elle doit lui être remise de nouveau**, avec ses changements expliqués oralement, contre un nouvel accusé de réception, avant toute donnée réelle sur la carte « Flotte en direct ». Les chauffeurs informés après cette date reçoivent directement cette version. La version wolof suit (point « Version wolof » ci-dessus).
- **Repère juridique** : la délibération n° 2020-00491/CDP porte sur la géolocalisation des véhicules des salariés. Son contenu exact (finalités admises, information des salariés, collecte hors temps de travail) est à vérifier avant de valider cette note.

---

# Votre tablette et la position de votre tricycle

**Note d'information remise aux chauffeurs de FIDJU**

[Nom de l'exploitant de FIDJU], votre employeur, vous remet cette note avant que vous commenciez à conduire un tricycle FIDJU. Elle explique ce que la tablette de votre tricycle enregistre, quand, pourquoi, qui le voit et combien de temps. Lisez-la ; posez vos questions à [nom ou fonction du contact] avant de signer.

## 1. La tablette du tricycle

Chaque tricycle FIDJU porte une tablette fixée, avec sa carte SIM. Elle sert à deux choses :

- elle fait tourner l'application FIDJU des chauffeurs : propositions de course, courses, navigation, encaissements ;
- elle donne la position du tricycle, comme un traceur GPS.

La tablette appartient au tricycle, pas à vous. Plusieurs chauffeurs peuvent conduire le même tricycle. Quand vous vous connectez avec votre matricule et votre mot de passe, la tablette sait que c'est vous qui conduisez. À la fin de votre service, vous êtes déconnecté.

**Votre téléphone personnel n'est jamais suivi.** FIDJU ne vous demande pas d'installer d'application sur votre téléphone.

## 2. Pendant votre service

Votre service commence quand vous l'ouvrez sur la tablette et se termine quand vous le fermez.

**Ce qui est enregistré**

- la position du tricycle, souvent : plus souvent pendant une course qu'à l'arrêt ;
- avec chaque position : l'heure, la vitesse, la direction et la précision du GPS ;
- l'heure d'ouverture et de fermeture de votre service, le tricycle utilisé, le kilométrage que vous saisissez au début et à la fin ;
- vos courses : départ, arrivée, heure, prix, mode de paiement ;
- vos encaissements en espèces et la remise de caisse en fin de service.

**Pourquoi**

- vous proposer les courses les plus proches de vous ;
- montrer au passager où vous êtes, pendant sa course seulement ;
- permettre à l'opérateur, au gestionnaire de flotte, au support et à l'administrateur de voir où sont les tricycles en service ;
- prévenir le gestionnaire si la tablette ne donne plus de nouvelles, ou si le tricycle sort de la zone de service ;
- vous porter secours, ou porter secours à un passager, si une alerte est déclenchée.
- [Rapprocher les trajets du tricycle et les courses enregistrées, pour repérer des courses faites sans l'application : finalité à confirmer, #23. À retirer si elle n'est pas retenue.]

**Qui voit**

- l'opérateur, le gestionnaire de flotte, le support et l'administrateur de FIDJU : la position des tricycles en service, en direct, sur la carte « Flotte en direct » du back-office, avec le nom du chauffeur en service ;
- le passager : la position de votre tricycle, de l'acceptation de sa course jusqu'à son arrivée, avec votre prénom et le tricycle ;
- un proche du passager, si le passager partage son trajet avec lui par un lien : l'état de la course et, de l'acceptation de la course jusqu'à sa fin, votre prénom, le numéro et la plaque du tricycle, et la dernière position connue du tricycle avec son heure. Toute personne qui a reçu ce lien peut ouvrir la page. La position n'est pas suivie en direct : elle change quand la personne actualise la page. Le lien fonctionne 2 heures au plus ; après la fin ou l'annulation de la course, la page ne montre plus que « Course terminée » ou « Course annulée », puis le lien s'arrête, au plus tard 15 minutes après ;
- le prestataire technique de FIDJU, Africa Blue Interaction, seulement pour réparer ou maintenir le système.

### Les propositions de course

Quand un passager commande une course, FIDJU cherche les tricycles en service les plus proches de lui, d'après leur dernière position. La course est proposée à un seul chauffeur à la fois, le plus proche en temps de trajet.

- **Ce que vous recevez** : une proposition sur la tablette, avec le départ, l'arrivée, le prix, le mode de paiement, le temps et la distance pour rejoindre le passager, et le temps qu'il vous reste pour répondre. Le nom et le numéro du passager n'y figurent pas.
- **Vous pouvez accepter ou refuser.** Si vous refusez, ou si vous ne répondez pas à temps, la course est proposée au chauffeur suivant, ou passe à l'opérateur de FIDJU.
- **Ce qui est enregistré** : pour chaque proposition, la course, vous-même, le tricycle et le service ; l'heure de la proposition et la fin du délai de réponse ; le temps et la distance estimés jusqu'au départ ; la réponse (acceptée, refusée, sans réponse dans le délai, ou retirée si la course n'est plus à prendre) et son heure. Aucune position n'y est gardée.
- **Pourquoi** : faire fonctionner l'attribution des courses et en régler les paramètres (distance de recherche, délai de réponse, nombre de chauffeurs sollicités). Les refus et les propositions restées sans réponse ne servent pas à évaluer votre travail.
- **Qui voit** : vous, pour la proposition en cours. Aucun écran du back-office ne montre les propositions faites aux chauffeurs.
- **Combien de temps** : 3 mois après la clôture de la proposition (votre réponse, la fin du délai ou le retrait), puis suppression automatique (section 7).

## 3. Hors service

> Hors service, le téléphone n'envoie pas sa position à FIDJU.

Ce rappel est prévu sur l'écran de connexion de la tablette. Dans ce rappel, « le téléphone » désigne l'appareil fixé au tricycle, que cette note appelle « tablette » ; il ne s'agit pas de votre téléphone personnel. La présente note en donne le détail.

En pratique :

- quand aucun service n'est ouvert sur le tricycle, **quelle que soit l'heure, la tablette ne mesure pas et n'envoie pas la position du tricycle à FIDJU**. Aucune position hors service n'est enregistrée, ni sur le serveur, ni pour une alerte ;
- il n'y a donc pas d'alerte quand un tricycle hors service se déplace ;
- les positions mesurées pendant votre service et pas encore envoyées à sa fermeture, par exemple à cause d'une coupure du réseau, partent quand le réseau revient. Ce sont des positions de votre service, pas des positions hors service ;
- sur la carte « Flotte en direct », le tricycle reste affiché, **grisé**, à l'endroit de sa dernière position pendant son dernier service, c'est-à-dire en général là où ce service a été fermé, avec l'heure de cette position. Votre nom n'est pas affiché à côté. Ce point grisé ne bouge pas : il reste le même jusqu'à l'ouverture du service suivant sur ce tricycle. Il est vu par les mêmes personnes que la carte des tricycles en service (section 2) ;
- comme pour tout téléphone, l'opérateur de la carte SIM sait, pour faire fonctionner son réseau, à peu près où se trouve l'appareil. FIDJU ne reçoit pas ces informations. [Service « Précision de la localisation Google » de l'appareil : coupé ou gardé selon l'essai, ADR 0053. S'il est gardé, le dire ici.]

Si FIDJU voulait un jour suivre les tricycles hors service, par exemple pour repérer un vol, vous recevriez d'abord une nouvelle note d'information, avant tout changement.

## 4. Service ouvert en dehors des heures d'ouverture

Les heures d'ouverture de FIDJU sont : [heures d'ouverture, à fixer]. Si votre service est encore ouvert en dehors de ces heures, la tablette continue d'envoyer la position du tricycle, comme pendant tout service, jusqu'à la fermeture du service. Pensez donc à fermer votre service à la fin de votre travail. [Fermeture automatique ou par le gestionnaire d'un service oublié : à décider, #24. Compléter ce paragraphe selon la décision.]

## 5. Ce que FIDJU ne fait pas

- FIDJU ne suit pas votre téléphone personnel.
- FIDJU ne reçoit aucune position d'un tricycle hors service, quelle que soit l'heure (section 3).
- Un tricycle hors service reste seulement affiché, grisé, à l'endroit de la fin de son dernier service, avec l'heure de cette position, jusqu'au service suivant (section 3).
- Vos refus de course et les propositions restées sans réponse ne servent pas à vous évaluer (section 2).
- La tablette n'enregistre ni le son ni l'image, et FIDJU n'écoute pas les appels. [À confirmer avec le réglage de la gestion des tablettes, #13.]
- La tablette ne peut pas couper le moteur du tricycle.
- [La vitesse enregistrée ne sert pas à noter votre conduite : à confirmer par l'employeur, #23.]
- Les passagers voient votre prénom et le tricycle, pas votre nom de famille. Ils ne voient pas votre numéro de téléphone personnel : le numéro qu'ils peuvent appeler pendant la course est [celui de la carte SIM de la tablette, à confirmer, #56]. Ils voient votre note moyenne pendant leur course, mais jamais le nombre de vos notes, ni les notes une à une, ni les commentaires, ni qui vous a noté (section 6, « Votre note moyenne, montrée aux passagers »).
- Le proche à qui un passager partage son trajet ne voit ni votre nom de famille, ni votre numéro de téléphone, ni votre photo, ni votre note (section 2).

## 6. Les autres informations sur vous

| Information | Pourquoi | Qui la voit |
| --- | --- | --- |
| Nom, prénom, matricule | Vous identifier, vous connecter à la tablette | Gestionnaire, administrateur |
| Mot de passe | Vous connecter | Personne : il n'est ni affiché ni enregistré en clair |
| Permis de conduire (numéro, dates, copie) et photo | Vérifier que vous pouvez conduire | Les personnes de [nom de l'exploitant de FIDJU] désignées par écrit, dont le gestionnaire de flotte (ci-dessous) |
| Pièce d'identité (numéro, dates, copie) | Vous identifier | Les mêmes personnes |
| Planning de vos services | Organiser la présence des tricycles | Le gestionnaire. Pour l'instant, vous ne le voyez pas sur la tablette |
| Kilométrage saisi | Suivre l'entretien du tricycle | Gestionnaire |
| Propositions de course et vos réponses | Attribuer les courses, régler l'attribution (section 2) | Vous, pour la proposition en cours |
| Encaissements, écarts déclarés, remise de caisse | Contrôler les recettes en espèces | Vous, le gestionnaire, l'administrateur, le comptable |
| Notes et commentaires des passagers | Suivre la qualité du service ; informer le passager de votre note moyenne | Le gestionnaire et le support : les notes et les commentaires. Le gestionnaire et l'administrateur : votre note moyenne. Vous : votre note moyenne, mise à jour une fois par jour. Les passagers : votre note moyenne seulement, pendant leur course (ci-dessous) |
| Alertes de sécurité que vous déclenchez | Vous porter secours | Opérateur, équipe d'astreinte |

### Vos pièces : permis, pièce d'identité, photo

Pendant le pilote, vos pièces ne sont pas enregistrées dans l'application ni sur le serveur de FIDJU. Le gestionnaire de flotte les garde à part, selon une consigne écrite :

- elles sont rangées sur un seul support, protégé et identifié ;
- elles ne sont jamais gardées sur un téléphone personnel, ni envoyées par WhatsApp, par courriel ou par SMS ;
- seules les personnes de [nom de l'exploitant de FIDJU] désignées par écrit, dont le gestionnaire de flotte, peuvent les consulter. Le prestataire technique, Africa Blue Interaction, n'y a pas accès ;
- une pièce remplacée, par exemple un permis renouvelé, est détruite dans les 30 jours ; après votre départ, votre dossier est gardé jusqu'à l'avis du juriste sur sa durée de conservation [durée à fixer, #25].

Pour la même raison, n'envoyez pas vos pièces par WhatsApp, par courriel ou par SMS. [Façon de remettre ses pièces au gestionnaire : à préciser par l'exploitant, #25.]

[Dossier dans l'application, reporté après le 22 décembre 2026 (ADR 0064) : à sa reprise, décrire ici le dossier chauffeur, l'alerte avant l'expiration du permis et les personnes qui y ont accès. Le tableau ci-dessus suivra l'ADR 0013. La conformité propose de vérifier la pièce d'identité sans en garder la copie et de retirer à l'administrateur l'accès aux fichiers (#25) ; ces changements demanderaient une nouvelle décision.]

### Votre note moyenne, montrée aux passagers

Après chaque course, le passager peut vous donner une note de 1 à 5 et écrire un commentaire. FIDJU calcule votre note moyenne et la montre aux passagers.

- **Pourquoi** : informer le passager sur le chauffeur qui vient le chercher. La note ne sert pas à attribuer les courses : une course est proposée au tricycle le plus proche, ou attribuée par l'opérateur, qui ne voit pas votre note.
- **Ce que voit le passager** : pendant sa course seulement, de l'acceptation jusqu'à l'arrivée, votre note moyenne avec une décimale, par exemple « 4,8 ★ ». Elle n'apparaît ni sur le reçu, ni dans l'historique de ses courses.
- **Calcul** : moyenne des notes que les passagers vous ont données pendant les 12 derniers mois. Les notes plus anciennes ne comptent plus. Le calcul est fait par le serveur de FIDJU, de la même façon pour tous les chauffeurs.
- **Seuil** : tant que vous avez moins de 5 notes sur ces 12 mois, aucune moyenne n'est montrée ; le passager voit « Nouveau chauffeur ». Ce libellé ne dit rien de la qualité de votre travail.
- **Ce que le passager ne voit jamais** : le nombre de vos notes, les notes une à une, les commentaires, ni qui vous a noté.
- **Au back-office** : seuls le gestionnaire de flotte et l'administrateur voient votre note moyenne, calculée de la même façon. L'opérateur et le support ne la voient pas.
- **Votre propre note** : vous voyez votre note moyenne sur la tablette. C'est la même que celle que voient les passagers, avec le même seuil (« Nouveau chauffeur » sous 5 notes), mais elle n'est mise à jour qu'une fois par jour, pendant la nuit, et non après chaque course : une note reçue dans la journée ne compte qu'à partir du lendemain. Vous ne pouvez donc pas relier un changement de votre note à une course précise, ce qui protège les passagers qui vous notent. Vous ne voyez ni le nombre de vos notes, ni les notes une à une, ni les commentaires sur la tablette ; vous pouvez les demander (« Vos droits »).
- **Ce que FIDJU fait des notes** : le gestionnaire de flotte et le support les lisent, avec les commentaires, pour suivre la qualité du service. [Usage des notes par l'employeur : à préciser par l'employeur, par exemple « les notes servent à parler avec vous de la qualité du service ; aucune sanction n'est prise sur la seule base de la note moyenne ». Engagement à confirmer.]
- **Vos droits** : vous pouvez demander à connaître votre note moyenne, vos notes et les commentaires qui vous concernent, et dire si une note vous paraît abusive (section 9). [Traitement d'une note abusive : à décider, #58.]

Les appels entre vous et les passagers passent par la tablette : [règle du numéro du passager et du journal d'appels, décision attendue, #56]. Ne notez jamais le numéro d'un passager.

## 7. Combien de temps

| Information | Durée de conservation |
| --- | --- |
| Positions pendant le service | 3 mois ; ensuite, il n'en reste que des statistiques, sans votre nom ni le tricycle. Les positions d'une course sont gardées avec la course. [Durées à confirmer par le juriste, ADR 0022, #17.] |
| Positions hors service | Aucune n'est enregistrée pendant le pilote (section 3). |
| Propositions de course et vos réponses | 3 mois après la clôture de la proposition. |
| Lien de partage du trajet | Le lien s'arrête 2 heures au plus après sa création, et au plus tard 15 minutes après la fin de la course. Il ne garde aucune position : la page lit la dernière position du tricycle au moment où elle est ouverte ou actualisée. |
| Permis, photo, pièce d'identité | Pendant votre emploi ; après votre départ : gardés jusqu'à l'avis du juriste [durée à fixer, #25]. Une pièce remplacée est détruite dans les 30 jours. |
| Notes et commentaires des passagers | 12 mois après la note. La note moyenne montrée aux passagers ne compte que les notes de ces 12 mois. |
| Encaissements et remises de caisse | Durée légale de conservation des documents comptables [à préciser par le comptable] |

Passé ces durées, les informations sont supprimées automatiquement. Les copies de sauvegarde s'effacent à leur tour après [durée de rotation des sauvegardes, à fixer].

## 8. Où sont gardées ces informations

Sur un serveur de la société OVHcloud, situé en Europe [pays et ville, à confirmer]. Seule exception pendant le pilote : vos pièces (permis, pièce d'identité, photo), gardées à part par le gestionnaire de flotte (section 6). Les échanges entre la tablette et le serveur sont chiffrés, le serveur et ses sauvegardes aussi. Ces traitements sont déclarés à la Commission de protection des Données Personnelles (CDP) : [référence du récépissé ou de l'autorisation, à compléter après le dépôt].

## 9. Vos droits

La loi sénégalaise n° 2008-12 sur la protection des données à caractère personnel vous donne des droits sur les informations qui vous concernent [liste exacte à vérifier par le juriste]. Vous pouvez notamment :

- demander à voir les informations que FIDJU garde sur vous, y compris les positions liées à vos services ;
- demander de corriger une information fausse ;
- poser une question sur l'usage de ces informations ;
- vous adresser à la CDP si vous pensez que vos droits ne sont pas respectés.

**Contact** : [nom ou fonction], [téléphone], [adresse]. Vous pouvez aussi venir en parler directement au dépôt.

## 10. Accusé de réception

Je, soussigné(e) [nom et prénom], chauffeur de FIDJU, matricule [matricule], reconnais avoir reçu cette note, en français et en wolof, et en avoir reçu l'explication orale. J'ai pu poser mes questions.

Fait à Ziguinchor, le [date].

Signature du chauffeur :

Signature du représentant de [nom de l'exploitant de FIDJU] :

Un exemplaire signé est remis au chauffeur, un autre est gardé par l'employeur.
