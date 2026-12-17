# 0089 — Réglage du paiement Wave par QR fixe, inactif par défaut

- Statut : acceptée
- Date : 17 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 17 décembre 2026, 22 h 24 (heure de Dakar), reportée dans l'issue #634 : **« #634 A et B »**. La réponse suit la recommandation.
- Question posée (issue #634) : « Faut-il ajouter au lot 1 un réglage qui coupe le paiement Wave par QR fixe tant que le compte marchand n'est pas ouvert ? »
- Complète : ADR 0081 (décision 1) et ADR 0082 (décision 1). Leur texte n'est pas modifié. Le QR fixe reste un moyen de paiement de toute course ; il n'est offert que si le réglage est actif.
- Numérotation : 0089 était libre sur `main` et sur les branches distantes le 17 décembre 2026 (dernière ADR : 0088).
- Issues : #634, #12 (compte marchand Wave) ; L1-RID-03, L1-PAY-02.

## Contexte

Le compte marchand Wave de Kanuuren n'est pas ouvert (#12). Le bouton « Payé par Wave » de l'app chauffeur est pourtant offert, et le cœur accepte la déclaration (`declareWaveQrPayment`) : la course passe à `PAYEE` sans argent reçu.

## Options proposées

- **A** : consigne seule, aucun code. Message aux 8 chauffeurs et contrôle quotidien des déclarations Wave par le gestionnaire.
- **B** : réglage dans le lot 1. Réglage du cœur, refus de la déclaration et bouton masqué quand il est inactif.
- **C** : ni l'un ni l'autre, seulement si le compte est ouvert avant le 22 décembre. Écartée par la réponse.

## Décision du titulaire

1. **Consigne (A).** Tant que le compte marchand n'est pas ouvert, les 8 chauffeurs reçoivent la consigne « espèces seulement, ne pas appuyer sur Payé par Wave », et le gestionnaire contrôle chaque jour les déclarations Wave.
2. **Réglage (B), dans le périmètre du lot 1.** Le cœur a un réglage « paiement Wave par QR fixe actif », **inactif par défaut**. Quand il est inactif, `declareWaveQrPayment` est refusé et le bouton est masqué dans l'app chauffeur.

## Lecture de l'équipe

Ces points ne sont pas dans la réponse du titulaire. Ils découlent des sources citées.

- **Où vit le réglage.** Variable de configuration du déploiement, lue au démarrage du cœur : `FIDJU_PAYMENT_WAVE_QR_ENABLED`, `false` si elle est absente. Ni écran, ni route pour la changer : aucune n'est demandée.
- **Refus.** `422 PAYMENT_PROVIDER_NOT_AVAILABLE`, code existant (« moyen de paiement non ouvert »). Rien n'est écrit : la course reste `TERMINEE`, un paiement Wave en ligne en attente n'est pas annulé, l'encaissement en espèces reste possible.
- **Ordre et mémorisation du refus.** Contrôle fait après « course déjà payée » et « statut qui n'autorise pas le paiement », avant le montant. Le refus est mémorisé avec la clé d'idempotence, comme toute erreur métier : la même clé rejouée reçoit le même refus, même si le réglage est devenu actif ; un nouveau geste porte une nouvelle clé.
- **Déclaration déjà enregistrée, rejouée après la coupure.** La réponse d'origine est rendue (règle d'idempotence du contrat).
- **Déclaration gardée sur le téléphone, jamais reçue par le cœur.** La déclaration passe par la file locale (ADR 0014). Reçue quand le réglage est inactif, elle est refusée comme les autres.
- **Bouton.** L'app lit `Shift.waveQrPaymentEnabled` avec son service ouvert. Champ absent ou `false` : bouton masqué. Si le réglage change pendant le service, le refus du cœur fait foi.
- **Sans effet** sur le paiement Wave en ligne (L1-PAY-02), ni sur les déclarations passées (lecture, rapprochement, remboursement, remise de caisse).

## Ce qui reste ouvert

D'ici la réponse du titulaire à ces deux questions, le réglage reste à sa valeur par défaut, inactif, en production.

- Qui décide d'activer le réglage, et à quelles conditions au-delà de l'ouverture du compte marchand (ADR 0081, question 22 : rapprochement comme condition de mise en service).
- Argent versé puis déclaration refusée : un passager a réellement payé par le QR, et la déclaration du chauffeur arrive au cœur quand le réglage est inactif. Le refus est appliqué : il découle de la décision 2. Seul le sort de l'argent déjà versé reste ouvert (proche des questions 3 et 10 de l'ADR 0081), **à trancher avant la première activation du réglage**. Le cas ne peut pas se produire avec le compte de Kanuuren tant que ce compte n'existe pas.

## Conséquences

- **Agent `architecte`** : contrat 3.26.0 (fait avec la présente ADR).
- **Agent `backend`** : réglage, refus avant toute écriture, champ `waveQrPaymentEnabled` de `openShift` et `getCurrentShift`. `payment` dépend déjà de `driver` : le réglage est porté par `shared`, lu par les deux modules, sans dépendance de `driver` vers `payment`. Tests avec le réglage actif, inactif et absent ; rejeu après coupure.
- **Agent `mobile`** (chauffeur) : bouton masqué aux deux endroits de l'écran de course qui l'affichent (course terminée, attente du paiement en ligne) ; message propre au refus ; l'encaissement en espèces reste possible, sans inviter à faire payer de nouveau un passager qui a déjà payé par Wave.
- **Agent `design`** : texte du refus et captures de l'écran sans le bouton.
- **Agent `devops`** : variable dans les fichiers `.env.example` et la configuration de déploiement, à `false`.
- **Agent `conformite`** : revue des pull requests du cœur et de l'app (`validation-humaine`).
- **Agent `qa`** : réglage inactif (bouton absent, refus, espèces) et actif (parcours de l'ADR 0082).
- **Agent `product-owner`** : consigne prête à envoyer (#634) ; suivi du contrôle quotidien avec le gestionnaire.
- Aucune autre ADR n'est modifiée.
