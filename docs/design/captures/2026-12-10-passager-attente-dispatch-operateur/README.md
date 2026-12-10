# Attente quand la demande passe à l'opérateur, app passager (L1-DSP-02, #154, partie 3)

Captures de l'app passager (téléphone en portrait, 360 × 800 dp, données fictives), produites par `mobile/passager/test/features/ride/tracking/ride_tracking_captures_test.dart` (`scripts/captures-tests.sh`, workflow `mobile-outillage`, action `captures-tests`).

| Fichier | Contenu |
| --- | --- |
| `01-dispatch-operateur-en-ligne.png` | Course `DISPATCH_OPERATEUR` : « Tous les tricycles sont occupés », texte de la maquette `p_aucun` et rappel de la course |
| `02-dispatch-operateur-hors-reseau.png` | Même état sans réseau : bandeau « Pas de connexion » au-dessus, dernier état connu gardé |
| `03-recherche.png` | Non-régression : course `RECHERCHE`, « Recherche d'un chauffeur… » (maquette `p_recherche`) inchangé |

`03-recherche.png` remplace l'ancienne capture `17-dispatch-operateur.png` du dossier `2026-12-06-mobile-suivi-course/`, qui montrait « Recherche d'un chauffeur… » pour une course `DISPATCH_OPERATEUR` (contenu identique, état désormais faux pour ce statut).

Écarts assumés avec la maquette `p_aucun` (prototype, `docs/design/prototype/js/ecrans-passager.js`) :

- pas de bouton « Appeler FIDJU » : aucun numéro FIDJU n'est servi à l'app ;
- pas de bouton « Annuler la demande » : l'écran de suivi n'a encore d'annulation dans aucun état (autre partie de L1-RID-04).

Référence : textes `p.aucun.titre` et `p.aucun.texte` de `docs/design/prototype/js/i18n.js`, repris mot pour mot dans `mobile/passager/lib/l10n/app_fr.arb`.
