# FIDJU — Note d'information des chauffeurs sur la géolocalisation

Équipe FIDJU, conformité et sécurité · brouillon du 23 octobre 2026, mis à jour le 31 octobre 2026 (note moyenne montrée aux passagers, ADR 0033 ; arbitrages du même jour, #58) et le 5 novembre 2026 (tricycle hors service affiché à la dernière position de son dernier service ; suivi en direct par le support et l'administrateur ; arbitrage du product owner titulaire, #123, ADR 0043) · story L0-07 (issue #62)

## Historique des versions

| Date | Changement |
| --- | --- |
| 23 octobre 2026 | Premier brouillon. |
| 31 octobre 2026 | Note moyenne montrée aux passagers (ADR 0033) et arbitrages du même jour (#58). |
| 5 novembre 2026 | Arbitrage du product owner titulaire du 5 novembre 2026 au soir (#123, ADR 0043) : un tricycle hors service reste sur la carte « Flotte en direct », grisé, à la dernière position de son dernier service, avec l'heure de cette position ; le support et l'administrateur voient, comme l'opérateur et le gestionnaire de flotte, la position des tricycles en service. Sections 2, 3 et 5 modifiées. |

## À l'attention de l'équipe (ne fait pas partie de la note remise)

- **Statut** : brouillon. À valider par le product owner titulaire et relire par un juriste avant toute remise. Les passages entre crochets `[…]` attendent une décision ou une information ; ils renvoient à leur issue.
- **Quand la remettre** : à chaque chauffeur, contre accusé de réception, avant son premier service réel, et dans tous les cas **avant l'activation de la collecte hors service** (ADR 0011, L1-TRK-01). Aussi avant tout test sur le terrain avec un vrai chauffeur.
- **Comment** : document écrit, en français et en wolof, accompagné d'une présentation orale en wolof par une personne de FIDJU, avec un temps pour les questions (revue de la PR #54, R27). Le besoin en diola ou en mandinka est à vérifier sur le terrain (ADR 0002) : prévoir au moins une explication orale dans la langue du chauffeur.
- **Version wolof** : emplacement prévu `docs/conformite/information-chauffeurs-wo.md`. Elle n'est pas rédigée ici : elle doit être traduite à partir de la version française validée, puis relue par un locuteur natif, idéalement de Ziguinchor. La traduction suit la version française ; toute modification de la note française entraîne celle de la version wolof.
- **Sources** : ADR 0001, 0003, 0010, 0011, 0012, 0013, 0033, 0043 ; dossier de conception, sections 2 et 8 ; L1-TRK-01, L1-TRK-03, L1-DRV-01 à L1-DRV-04, L1-RID-04, L1-SAF-01, L1-SAF-02 ; issues #17, #23 (rappel C27), #24, #25, #34, #56, #58, #123 ; `registre-traitements.md` (T3, T4, T5, T8).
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

- elle fait tourner l'application FIDJU des chauffeurs : courses, navigation, encaissements, planning ;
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
- le passager : la position de votre tricycle, de l'acceptation de sa course jusqu'à son arrivée, avec votre prénom et le tricycle ;
- le prestataire technique de FIDJU, Africa Blue Interaction, seulement pour réparer ou maintenir le système.

## 3. Hors service, pendant les heures d'ouverture de FIDJU

> Hors service, pendant les heures d'ouverture, la tablette envoie sa position de temps en temps pour repérer un déplacement du tricycle. Seul le gestionnaire de flotte est averti, en cas de déplacement. En dehors des heures d'ouverture, rien n'est envoyé. Détails : note d'information remise par FIDJU.

Ce rappel est prévu sur l'écran de connexion de la tablette. La présente note en donne le détail.

En pratique :

- les heures d'ouverture de FIDJU sont : [heures d'ouverture, à fixer] ;
- hors service, le tricycle reste au dépôt de FIDJU : [adresse du dépôt, à définir, #23] ;
- la tablette envoie alors une position environ toutes les [cadence hors service, à fixer] ;
- ces positions **ne sont pas affichées sur la carte**. Personne ne suit le tricycle en direct quand vous n'êtes pas en service ;
- sur la carte « Flotte en direct », le tricycle reste quand même affiché, **grisé**, à l'endroit de sa dernière position pendant son dernier service, c'est-à-dire en général là où ce service a été fermé, avec l'heure de cette position. Votre nom n'est pas affiché à côté. Ce point grisé ne bouge pas : il reste le même jusqu'à l'ouverture du service suivant sur ce tricycle. Il est vu par les mêmes personnes que la carte des tricycles en service (section 2) ;
- le déplacement se mesure depuis l'endroit où se trouvait le tricycle à la fermeture de son dernier service. Si cet endroit n'est pas connu, il se mesure depuis la première position envoyée hors service pendant les heures d'ouverture ;
- si le tricycle s'éloigne de ce point de plus de [seuil de déplacement, à fixer], le gestionnaire de flotte reçoit une alerte. Une position trop imprécise ne déclenche pas d'alerte. L'opérateur, le support et les passagers ne voient pas cette alerte ;
- il n'y a qu'une alerte à la fois par tricycle. Elle se ferme automatiquement à l'ouverture d'un service sur ce tricycle ;
- l'alerte indique le tricycle, sa position et le dernier chauffeur qui l'a conduit en service. **Ce n'est pas une preuve que vous avez déplacé le tricycle** : une autre personne a pu le faire ;
- le gestionnaire peut vous appeler pour comprendre ce qui se passe. Il vous pose des questions sur le tricycle, pas sur votre vie privée. Vous pouvez toujours donner votre explication. [Aucune sanction n'est prise sur la seule base de l'alerte : engagement à confirmer par l'employeur.]

**Pourquoi** : protéger le tricycle (vol, usage non prévu) et les recettes de FIDJU.

## 4. En dehors des heures d'ouverture

Quand aucun service n'est ouvert, **la tablette n'envoie rien.** Aucune position n'est enregistrée, ni sur le serveur, ni pour une alerte.

[Service encore ouvert après la fermeture de FIDJU : le cas n'est pas encore tranché (question ouverte de L1-TRK-01, et fermeture automatique d'un service oublié, #24). Compléter ce paragraphe selon la décision.]

## 5. Ce que FIDJU ne fait pas

- FIDJU ne suit pas votre téléphone personnel.
- FIDJU ne reçoit aucune position hors service en dehors des heures d'ouverture.
- FIDJU n'affiche aucune position envoyée par un tricycle hors service. Le tricycle reste seulement affiché, grisé, à l'endroit de la fin de son dernier service, avec l'heure de cette position, jusqu'au service suivant (section 3).
- La tablette n'enregistre ni le son ni l'image, et FIDJU n'écoute pas les appels. [À confirmer avec le réglage de la gestion des tablettes, #13.]
- La tablette ne peut pas couper le moteur du tricycle.
- [La vitesse enregistrée ne sert pas à noter votre conduite : à confirmer par l'employeur, #23.]
- Les passagers voient votre prénom et le tricycle, pas votre nom de famille. Ils ne voient pas votre numéro de téléphone personnel : le numéro qu'ils peuvent appeler pendant la course est [celui de la carte SIM de la tablette, à confirmer, #56]. Ils voient votre note moyenne pendant leur course, mais jamais le nombre de vos notes, ni les notes une à une, ni les commentaires, ni qui vous a noté (section 6, « Votre note moyenne, montrée aux passagers »).

## 6. Les autres informations sur vous

| Information | Pourquoi | Qui la voit |
| --- | --- | --- |
| Nom, prénom, matricule | Vous identifier, vous connecter à la tablette | Gestionnaire, administrateur |
| Mot de passe | Vous connecter | Personne : il n'est ni affiché ni enregistré en clair |
| Permis de conduire (numéro, dates, copie) et photo | Vérifier que vous pouvez conduire ; alerte avant l'expiration du permis | Gestionnaire, administrateur |
| Pièce d'identité (numéro, dates, copie) | Vous identifier | Gestionnaire, administrateur |

[Dossier chauffeur : le tableau suit l'ADR 0013. La conformité propose de vérifier la pièce d'identité sans en garder la copie et de retirer à l'administrateur l'accès aux fichiers (#25). Ces changements demanderaient une nouvelle décision ; mettre le tableau à jour si elle est prise.]
| Planning de vos services | Organiser la présence des tricycles | Vous, le gestionnaire |
| Prise de service en dehors de votre planning | Prévenir le gestionnaire (retard, autre tricycle) | Le gestionnaire seulement |
| Kilométrage saisi | Suivre l'entretien du tricycle | Gestionnaire |
| Encaissements, écarts déclarés, remise de caisse | Contrôler les recettes en espèces | Vous, le gestionnaire, l'administrateur, le comptable |
| Notes et commentaires des passagers | Suivre la qualité du service ; informer le passager de votre note moyenne | Le gestionnaire et le support : les notes et les commentaires. Le gestionnaire et l'administrateur : votre note moyenne. Vous : votre note moyenne, mise à jour une fois par jour. Les passagers : votre note moyenne seulement, pendant leur course (ci-dessous) |
| Alertes de sécurité que vous déclenchez | Vous porter secours | Opérateur, équipe d'astreinte |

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
| Positions pendant le service | [à fixer, #17] |
| Positions hors service | [à fixer, plus courte que celle des positions en service, #17] |
| Alertes de circulation hors service | [à fixer, #23] |
| Permis, photo, pièce d'identité | Pendant votre emploi ; après votre départ : [à fixer, #25]. Une pièce remplacée est supprimée [délai à fixer]. |
| Notes et commentaires des passagers | 12 mois après la note. La note moyenne montrée aux passagers ne compte que les notes de ces 12 mois. |
| Encaissements et remises de caisse | Durée légale de conservation des documents comptables [à préciser par le comptable] |

Passé ces durées, les informations sont supprimées automatiquement. Les copies de sauvegarde s'effacent à leur tour après [durée de rotation des sauvegardes, à fixer].

## 8. Où sont gardées ces informations

Sur un serveur de la société OVHcloud, situé en Europe [pays et ville, à confirmer]. Les échanges entre la tablette et le serveur sont chiffrés, le serveur et ses sauvegardes aussi. Ces traitements sont déclarés à la Commission de protection des Données Personnelles (CDP) : [référence du récépissé ou de l'autorisation, à compléter après le dépôt].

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
