# Maquettes de référence

Cinq écrans de référence ont été validés comme direction visuelle le 21 octobre 2026. Ils servent de base aux apps et au back-office ; les détails (prix, durées, montants) restent à définir et apparaissent entre crochets.

## Charte

- Couleurs : jaune `#F6C21C` (action principale, marqueurs des tricycles), noir `#141414` (texte, bandeaux d'état), vert `#1B7A2E` (disponible, succès, arrivée), rouge `#B42318` (alerte uniquement), fond carte `#EEF0E6`.
- Police : Outfit (400 à 800).
- Boutons principaux : fond jaune, texte noir, coins arrondis 18 px, hauteur 60 px sur le téléphone du passager, 72 px sur le téléphone du chauffeur (96 px pour les gestes clés : course hélée, terminer la course, encaisser).
- Icônes : traits simples, toujours accompagnées d'un libellé. Pas d'emoji.

## App passager (téléphone, 390 × 844)

1. **Accueil** : carte plein écran avec les tricycles disponibles en jaune ; en haut, logo et compte (français seul, sans bascule de langue : ADR 0057) ; bandeau « [n] tricycles disponibles près de vous » ; volet bas avec « Où allez-vous ? », champ de recherche (quartier, repère, adresse), départ « ma position » et raccourcis de repères (Marché Saint-Maur, Gare routière, Hôpital régional, Maison) ; barre de navigation Accueil, Mes courses, Paiement, Compte.
2. **Prix et paiement** : trajet tracé sur la carte ; départ et arrivée ; encart « Tricycle FIDJU · 3 places · [prix] FCFA · Prix fixé avant le départ » ; choix du paiement Wave, Orange Money ou espèces ; bouton « Commander le tricycle ».
3. **Suivi du chauffeur** : bandeau noir « Votre chauffeur arrive dans [x] min » ; étapes Acceptée, Sur place, En course ; carte du chauffeur (avatar à la seule initiale du prénom, prénom, numéro du tricycle et plaque ; note moyenne « 4,8 ★ », ou « Nouveau chauffeur » sous 5 notes, ADR 0018 et 0033) ; boutons Appeler, Partager, Alerte (rouge) ; rappel du prix et du mode de paiement, bouton Annuler.

## App chauffeur (téléphone fixé au tricycle, portrait, 360 × 800 dp)

Depuis l'ADR 0056 (12 novembre 2026), l'app chauffeur tourne sur un téléphone Android fixe, en portrait : le format de référence est 360 × 800 dp, barre d'état de 32 dp comprise, sans barre de navigation (mode kiosque). Un geste principal par écran, en jaune, atteignable sans défiler. Tailles tactiles de l'ADR 0058 : 64 dp au moins, 72 dp pour les actions principales, 96 dp pour les gestes clés. Textes en français seul (ADR 0057) ; le mot « téléphone » remplace « tablette » dans ce que lit le chauffeur.

4. **Course proposée** : carte en haut, avec l'itinéraire du tricycle vers la prise en charge ; au-dessus, un panneau noir à coins arrondis. Dans le panneau, de haut en bas : le titre « Nouvelle course » et l'origine de la course (« App passager » ou « Opérateur ») ; la barre jaune de temps restant, avec « Temps restant pour répondre » (le délai est un paramètre d'administration, L1-DSP-01 : aucun chiffre n'est affiché) ; la carte du trajet, avec la prise en charge en repère local, la distance et le temps jusqu'à elle, puis l'arrivée ; le montant dû (500 FCFA, ADR 0007) et le mode de paiement, « après la course » (ADR 0009) ; enfin « Accepter » (bouton jaune de 72 dp, geste principal) et « Refuser » (bouton à contour blanc de 64 dp) l'un sous l'autre, jamais côte à côte. Pas de bouton de course hélée sur cet écran. Sans réseau, la réponse ne peut pas partir : les deux boutons sont inactifs, une ligne au-dessus dit pourquoi, et la course passe à un autre tricycle faute de réponse. Après un refus ou un délai écoulé, le chauffeur revient à l'écran Disponible avec un message (« Course refusée. Elle est proposée à un autre tricycle, ou transmise à l'opérateur. ») ; il n'a pas de « revoir la proposition » : le chauffeur qui refuse n'est pas reproposé pour la même course.

   Les écrans qui suivent reprennent le même gabarit (carte, panneau noir avec le statut en pastille, puis les actions) : **Vers le passager** (« Je suis arrivé » en principal, « Appeler le passager » et « Annuler la course » en secondaires), **Sur place** (« Démarrer la course »), **En course** (« Terminer la course », 96 dp, et « Alerte » en rouge, avec le montant dû et le mode de paiement) et **Course hélée** (« Terminer la course » en 96 dp, destination facultative ajoutée par un choix de repère).

## Back-office (web, à partir de 1280 px)

5. **Flotte en direct** : menu latéral noir (Flotte en direct, Courses, Chauffeurs et services, Caisse, Véhicules et tablettes, Tarifs et zones, Support) ; bouton « Créer une course pour un client » ; carte avec zone de service et les 3 tricycles numérotés et leur statut ; liste des véhicules (en course, disponible, tablette silencieuse avec bouton Appeler) ; demandes sans chauffeur avec bouton Attribuer ; tableau des remises de caisse à valider.
