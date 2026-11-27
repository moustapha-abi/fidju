# 0070 — Réserve « compte Apple » au jalon G2 : Android démontré par APK direct

- Statut : acceptée
- Date : 26 novembre 2026
- Décideur : Moustapha, product owner titulaire. Décision du 26 novembre 2026 (option A), consignée dans l'issue #11. Option écartée : B, attendre le compte Apple sans réserve.
- Complète : ADR 0036 (M. THIAM titulaire des comptes des stores), `docs/backlog/planning-lot-1.md` (section 1.3, critères 1 et 2 de G2 ; risque R10).
- Source : `docs/backlog/actions/L0-H2-reception-duns.md`, sections 12 à 15 (branche `lot0/actions-l0-h2-reception-duns`).

## Contexte

Les comptes Google Play et Apple de Kanuuren SUARL attendent le numéro D-U-N-S, demandé le 30 octobre 2026 (délai annoncé par Google : 30 jours, soit vers le 29 novembre). Après le dépôt, Apple n'annonce aucun délai de validation d'une organisation ; quatre cas relevés sur le forum Apple Developer dépassent trois semaines, l'un deux mois (section 14). TestFlight avant le jalon G2 du 22 décembre n'est donc pas garanti.

## Décision

1. **Réserve activée le 26 novembre 2026.** Le jalon G2 peut être prononcé avec une réserve sur la partie iOS des critères 1 et 2 si le compte Apple n'est pas validé à temps.
2. **Démonstration au jalon G2.** Android : app passager installée par APK direct en recette si la piste de test fermée de Google Play n'est pas ouverte. iOS : compilation en CI et parcours sur simulateur.
3. **Levée de la réserve.** Dès la validation du compte Apple : build TestFlight et parcours du critère 2 sur iPhone, preuve dans #11.
4. **Rien n'est abandonné.** Les démarches D-U-N-S, Google Play et Apple continuent ; la réserve ne dispense d'aucune d'elles.

## Conséquences

- Product owner délégué : noter la décision dans #11 ; message de réservation du créneau à M. THIAM (30 novembre au 4 décembre) préparé, envoyé par le titulaire au plus tard le 27 novembre ; au dépôt de l'inscription Apple, noter l'identifiant d'inscription dans #11 et, sans nouvelle après 10 jours ouvrés, préparer le message au support Apple Developer.
- Agent `qa` : procès-verbal de recette du lot 1 avec la réserve écrite si elle n'est pas levée, et preuve du parcours Android par APK direct.
- Agent `mobile` et `devops` : APK de recette signée et installable sans Google Play ; compilation iOS en CI maintenue.
- En 2027, Google étend la vérification des développeurs aux APK installées hors Play : toute APK distribuée hors Play devra alors être signée par le compte vérifié de Kanuuren SUARL (section 12).
