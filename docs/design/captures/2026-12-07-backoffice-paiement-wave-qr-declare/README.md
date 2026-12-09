# Captures : paiement « payé par Wave » déclaré par le chauffeur, dans le détail d'une course

Story L1-RID-03, partie back-office (issue #565), branche `lot1/backoffice-paiement-wave-qr-declare`. Section « Paiements » du volet de détail d'une course (écran « Courses »), rôle gestionnaire de flotte, à 1280 px et 1440 px de large, fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-declaration-heures-egales-{1280,1440}.png` | Déclaration par le QR du tricycle (course hélée, `Ride.paymentStatus` à `SUCCEEDED`, « Payée le » égal à l'heure de réception) : « Wave », pastille « Déclaré par le chauffeur », mention « non confirmée par Wave », montant, chauffeur, tricycle, heure sur le téléphone et heure de réception identiques |
| `02-declaration-rejouee-heures-differentes-{1280,1440}.png` | Déclaration mise en file puis rejouée (course hélée, même cohérence) : heure sur le téléphone 09:21, heure de réception 11:42 (elle fait foi), les deux visibles |
| `03-wave-en-ligne-comparaison-{1280,1440}.png` | Paiement Wave en ligne (`ONLINE_CHECKOUT`), affichage inchangé, pour comparaison |

## Méthode

Back-office servi en local (`ng serve`) avec une session simulée à la place de Keycloak (substitution temporaire, non versionnée), API simulée par Playwright (Chromium) avec des données fictives (« DÉMO », tricycle 02, plaque DEMO-ZG-02) cohérentes avec le contrat : origine « Hélée » pour 01 et 02, `paymentStatus` à `SUCCEEDED`, `paidAt` égal à `createdAt` du paiement. Le bloc « État du paiement » de l'écran réel affiche le libellé du statut du paiement, « Réussi », pas « Payé » ; la course elle-même est « Payée ». Le bandeau « Connexion au direct… » est celui de l'état sans courtier, le direct n'étant pas simulé ici ; la mise à jour en direct est couverte par les tests unitaires.
