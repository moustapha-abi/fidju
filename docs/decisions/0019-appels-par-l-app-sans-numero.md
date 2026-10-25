# 0019 — Appels entre passager et chauffeur lancés par l'app, sans affichage du numéro

- Statut : acceptée
- Date : 24 octobre 2026
- Décideur : Moustapha, product owner (arbitrage écrit du 24 octobre 2026, issue #56)

## Contexte

Le prototype annonçait des appels « à numéro masqué », mais ni le dossier ni le contrat ne prévoient de service de masquage.

La tablette est partagée entre les chauffeurs. Un appel passé par le composeur Android y laisserait le numéro du passager dans le journal d'appels. Cela contredit la règle « numéro du passager visible du chauffeur uniquement pendant la course » (constat B11, revue de la PR #54).

Trois options étaient ouvertes :

- (a) un relais masqué d'un opérateur télécom ;
- (b) un appel lancé par l'app, avec journal effacé et tablette en mode kiosque ;
- (c) le numéro affiché pendant la course.

## Décision

**Option (b) :**

- l'appel entre passager et chauffeur est lancé depuis l'app, sans afficher le numéro ;
- le journal d'appels de la tablette est effacé à la fin de chaque course ;
- en mode kiosque (MDM), le composeur, le journal d'appels et les SMS de la tablette sont inaccessibles au chauffeur ;
- le numéro de l'appelant n'est pas affiché pour les appels entrants.

## Conséquences

- L'architecte et l'agent `mobile` chiffrent l'option avant la story concernée du lot 1. Le chiffrage couvre :
  - ce qu'Android permet en mode kiosque : effacement du journal d'appels, masquage de l'appelant entrant ;
  - l'app passager sur Android et iOS : l'appel passe par l'écran d'appel du système, et le numéro de la carte SIM de la tablette reste dans l'historique du téléphone ;
  - la distribution de l'app chauffeur : les permissions de Google Play sur le journal d'appels décident si l'effacement passe par l'app, par la politique MDM ou par une distribution hors Play ;
  - un essai sur une tablette réelle.
- Le numéro du passager n'est livré à la tablette que de `ACCEPTEE` à `SUR_PLACE`, comme le prévoit l'issue #56 dans toutes les options. Le contrat d'API est à aligner.
- Les écrans ne parlent plus de « numéro masqué ». Ils disent seulement que le numéro n'est pas affiché.
- Si le chiffrage montre qu'Android ne permet pas l'option (b), le choix revient au product owner par une nouvelle décision.
