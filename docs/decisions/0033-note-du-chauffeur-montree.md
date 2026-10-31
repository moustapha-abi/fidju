# 0033 — Note du chauffeur montrée au passager, à partir de 5 notes

- Statut : acceptée
- Date : 31 octobre 2026
- Décideur : Moustapha, product owner (arbitrages écrits du 31 octobre 2026, issue #58)
- Remplace : ADR 0018 pour la note moyenne ; l'avatar à la seule initiale du prénom reste en vigueur

## Contexte

L'ADR 0018 retirait la note moyenne du chauffeur des écrans du passager. Elle suivait l'avis de la conformité sur le prototype (constat C24 de `docs/conformite/revue-pr-54-prototype-parcours.md`), qui faisait trois remarques :

- la note est l'évaluation d'un salarié, montrée à chaque passager ;
- elle est instable au début du pilote, faute de notes en nombre suffisant ;
- elle ne sert pas au choix du passager, puisque le dispatch est automatique : le passager ne choisit pas son chauffeur.

Le 31 octobre 2026, le product owner titulaire a écrit : « les passagers doivent voir la note du chauffeur finalement ». Il a ensuite fixé le seuil d'affichage et le format.

L'avis de la conformité sur cette proposition a relevé trois points (constats C82 à C84, réserves R106 à R108) : un arrondi faussé par le calcul en virgule flottante, une note déjà présente dans deux autres vues du contrat sans règle de calcul (le profil du chauffeur, la liste des chauffeurs du back-office, ouverte à l'opérateur), et une durée de conservation déjà fixée par la politique de confidentialité publiée. Le product owner titulaire a tranché les points qui lui revenaient le même jour, dans le dernier commentaire de l'issue #58.

Les trois remarques ne disparaissent pas, mais deux règles répondent à l'instabilité :

- **Seuil de 5 notes.** En dessous, aucune moyenne n'est affichée : une ou deux notes isolées ne suffisent pas à classer un chauffeur. Le passager voit « Nouveau chauffeur », qui ne dit rien de la qualité du chauffeur.
- **Fenêtre de 12 mois glissants.** La moyenne ne porte que sur les notes récentes. Une mauvaise série du début du pilote cesse de peser au bout d'un an, et la note suit le service rendu aujourd'hui.

Les deux autres remarques demeurent. La note reste l'évaluation d'un salarié : ce traitement doit être porté à la connaissance des chauffeurs (voir Conséquences). Le passager ne choisit toujours pas son chauffeur : la note l'informe et le rassure, elle ne modifie pas l'attribution.

## Décision

- **Où.** La note moyenne du chauffeur s'affiche sur les écrans de suivi de la course du passager : Acceptée, Sur place, En course (statuts `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE`).
- **Format.** « 4,8 ★ » : une décimale, séparée par une virgule, suivie d'une étoile. Une moyenne entière garde sa décimale (« 5,0 ★ »).
- **Calcul.** Moyenne des notes reçues par le chauffeur de la part des passagers sur les 12 derniers mois glissants, à l'instant de la lecture.
- **Seuil.** La moyenne ne s'affiche qu'à partir de 5 notes sur la période. En dessous, le passager voit « Nouveau chauffeur ».
- **Côté serveur.** Le serveur calcule la moyenne, applique le seuil et arrondit à une décimale (au dixième le plus proche, la moitié vers le haut). L'app passager ne reçoit que la valeur arrondie, ou rien sous le seuil. Le nombre de notes et les commentaires ne sont jamais transmis au passager.
- **Arrondi en nombres entiers.** Le module `safety` fournit le nombre `n` et la somme `s` des notes de la fenêtre, deux entiers. La note, en dixièmes, vaut ⌊(20 × s + n) / (2 × n)⌋, calculée en division entière : c'est la moyenne s / n arrondie au dixième le plus proche, la moitié vers le haut. Aucune moyenne n'est calculée en virgule flottante : 4,35 n'a pas de valeur exacte en binaire, et un arrondi fait sur un nombre à virgule flottante peut donner 4,3. Exemples, vérifiés : 87 points pour 20 notes (moyenne 4,35) donnent 44 dixièmes, soit « 4,4 ★ » ; 93 pour 20 (4,65) donnent 47, soit « 4,7 ★ » ; 38 pour 8 (4,75) donnent 48, soit « 4,8 ★ » ; 25 pour 5 (5) donnent 50, soit « 5,0 ★ ».

Arbitrages du product owner titulaire du 31 octobre 2026 (issue #58, dernier commentaire) :

- **Back-office.** Seuls le gestionnaire de flotte (`FLEET_MANAGER`) et l'administrateur (`ADMIN`) voient la note du chauffeur. Elle est calculée comme celle que voit le passager : 12 mois glissants à l'instant de la lecture, à partir de 5 notes, même arrondi. L'opérateur (`OPERATOR`) et le support (`SUPPORT`) ne la voient pas. Elle ne sert pas à l'attribution des courses, ni automatique (L1-DSP-01) ni manuelle (L1-DSP-02).
- **Le chauffeur voit sa propre note.** C'est la même valeur que celle que voit le passager (fenêtre de 12 mois, seuil de 5 notes, même arrondi, « Nouveau chauffeur » en dessous), mais recalculée une fois par nuit et non après chaque course. Le chauffeur ne peut donc pas rapprocher une variation de sa note de sa dernière course, ni retrouver le passager qui l'a donnée. La valeur du jour porte sur les notes enregistrées pendant les 12 mois qui précèdent le dernier passage de minuit (00 h 00, fuseau `Africa/Dakar`, ADR 0015). L'instant d'enregistrement d'une note est l'heure du serveur à sa réception, jamais l'heure de l'appareil : une note envoyée depuis une file hors ligne compte à sa réception.
- **Signalements.** Les signalements sont conservés 12 mois à compter de leur dépôt.

## Conséquences

- **Contrat d'API.** Version mineure du contrat (2.2.0).
  - `DriverSummary` reçoit un champ facultatif et nullable `averageRating`, renseigné seulement dans la vue du passager et pendant `ACCEPTEE`, `SUR_PLACE` et `EN_COURSE` ; `null` sous le seuil.
  - `Driver.averageRating` (liste des chauffeurs du back-office, `listDrivers`) suit la même règle, n'est renvoyé qu'au gestionnaire de flotte et à l'administrateur, et est absent de la réponse pour l'opérateur et le support.
  - `UserProfile.averageRating` (`getMyProfile`) donne au chauffeur sa propre note, recalculée une fois par nuit.
  - Le module `driver` calcule ces trois valeurs à partir du nombre et de la somme des notes fournis par `safety` (`docs/conception/evenements-modules.md`). Aucune note n'est enregistrée par course ni par nuit : la valeur est recalculée à chaque lecture, sur une fenêtre qui finit à l'instant de la lecture (passager, back-office) ou au dernier passage de minuit (chauffeur).
- **Écrans du passager.** Le prototype (agent `design`) et l'app passager (agent `mobile`) affichent la note, ou « Nouveau chauffeur », sur la carte du chauffeur des trois écrans de suivi. La story L1-RID-04 porte les critères d'acceptation, la story L1-SAF-02 le calcul.
- **Accessibilité.** La note a un libellé accessible complet : « Note moyenne 4,8 sur 5 ». L'étoile seule n'est pas lue par le lecteur d'écran.
- **Wolof.** Les textes « Nouveau chauffeur » et « Note moyenne … sur 5 » sont dans les fichiers de traduction `fr` et `wo`. Le texte wolof est relu par un locuteur natif avant la publication.
- **Information des chauffeurs.** La note d'information des chauffeurs doit leur dire que leur note moyenne est montrée aux passagers, avec le seuil et la période de calcul, qu'elle est vue au back-office par le gestionnaire de flotte et l'administrateur seulement, qu'elle ne sert pas à l'attribution des courses, et qu'ils voient leur propre note, recalculée chaque nuit. L'agent `conformite` met à jour, dans la même pull request, la note d'information, le registre des traitements et le dossier CDP (M16).
- **Conservation.** La politique de confidentialité publiée, approuvée par le product owner titulaire à la fusion de la PR #92, fixe la conservation des notes et des commentaires à 12 mois après leur enregistrement. Les signalements sont conservés 12 mois après leur dépôt (arbitrage du 31 octobre 2026 ci-dessus). La fenêtre de calcul de la moyenne (12 mois) n'est donc jamais plus longue que la conservation des notes. La purge passe chaque nuit, au passage de minuit (`Africa/Dakar`) : elle supprime les notes et commentaires enregistrés plus de 12 mois avant ce passage, et les signalements déposés plus de 12 mois avant. Une note est donc supprimée dans les 24 heures qui suivent ses 12 mois, après être sortie de la fenêtre de calcul, et les notes qui comptent dans la valeur du jour du chauffeur restent présentes jusqu'à la nuit suivante. Le cœur refuse de démarrer si le seuil est inférieur à 1 ou si la fenêtre dépasse la durée de conservation des notes. Le sort des notes d'un passager qui supprime son compte reste ouvert (question 9 de L1-ACC-03).
- **Avatar.** L'avatar du chauffeur garde la seule initiale de son prénom, ou sa photo si L1-DRV-03 la retient (ADR 0018, inchangée sur ce point).
