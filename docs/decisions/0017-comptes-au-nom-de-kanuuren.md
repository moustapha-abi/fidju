# 0017 — Comptes des stores et du paiement au nom de Kanuuren SUARL

- Statut : acceptée
- Date : 24 octobre 2026
- Décideur : Moustapha, product owner (arbitrage et précisions écrits du 24 octobre 2026, issues #11 et #12)
- Précise l'ADR 0008 pour les comptes des stores et des opérateurs de paiement : les agents ne pré-remplissent pas les formulaires en ligne de ces portails.

## Contexte

Les comptes développeur Apple et Google Play et le compte marchand Wave exigent une entité juridique. Trois options étaient ouvertes (#11) :

1. comptes organisation au nom de l'exploitant de FIDJU ;
2. comptes organisation d'ABI, puis transfert ;
3. comptes individuels de M. THIAM.

Une création déléguée d'un compte Meta Business a déjà été bloquée pour création automatisée.

## Décision

- **Option 1.** Les comptes Apple Developer, Google Play Console, Wave Business et Orange Money (lot 2) sont ouverts en compte organisation au nom de l'exploitant de FIDJU, **Kanuuren SUARL** (NINEA 013380093, Santhiaba, Ziguinchor). Les applications sont publiées sous le nom FIDJU.
- **Repli sur l'option 2** (comptes d'ABI, puis transfert) si l'entité n'est pas immatriculée au début du lot 1.
- **ABI crée les comptes pour le compte de M. THIAM** et prend en charge le paiement des frais pour son compte.
- **Adresse des comptes** : `contact@fidju.sn` (domaines `fidju.sn` et `fidju.app` acquis).
- **Création à la main.** Les comptes des stores et les comptes marchands (Wave, Orange Money) sont créés à la main par le titulaire. Le titulaire est la personne physique qui fait la saisie pour Kanuuren SUARL. Elle reste à désigner dans #11 : un membre d'ABI ou M. THIAM. Aucun agent ni outil automatisé ne remplit ces formulaires, même en brouillon, ni ne se connecte aux portails.
- **Clés API.** Les clés, de test comme de production, sont créées par le titulaire dans le portail. Elles ne passent jamais par un agent ni par le dépôt.

## Conséquences

- Le numéro D-U-N-S de Kanuuren SUARL est à demander dès réception du RCCM, avec un nom et une adresse identiques au RCCM.
- Les mêmes raison sociale, NINEA, RCCM, adresse et téléphone sont utilisés partout : stores, Wave, Orange Money, dossier CDP (responsable de traitement, M1), mentions légales du reçu (#31).
- Apple vérifie que la personne qui inscrit l'organisation a le pouvoir d'engager la société. Si le titulaire est un membre d'ABI, un mandat écrit de Kanuuren SUARL sera sans doute nécessaire. Ce point est à faire vérifier par un juriste.
- Un seul compte par store et par opérateur. En cas de refus, on passe par le support plutôt que de refaire une demande.
- Les agents préparent les pièces, les valeurs à saisir, la marche à suivre et les messages. Le dernier geste reste humain (ADR 0008).
