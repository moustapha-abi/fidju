# Captures : « Session expirée » et « Téléphone désactivé » (app chauffeur Flutter)

Issue #546 (états d'exception de l'app chauffeur, partie 5 sur 5 de #301). Maquettes de référence : `docs/design/prototype/js/ecrans-chauffeur.js`, `E.c_session` et `E.c_desactive` (validées par #529) ; propositions 32 et 33 de `docs/design/README.md`. ADR 0021 (session), ADR 0040 point 9 (téléphone révoqué), ADR 0056 (téléphone en portrait), ADR 0057 (français seul), ADR 0058 (tailles). Golden tests de `mobile/chauffeur/test/features/session/session_end_captures_test.dart`, produits par `mobile/scripts/captures-tests.sh` (action `captures-tests` du workflow `mobile-outillage.yml`), à 360 × 800 dp, police Outfit, logo FIDJU, données fictives, sans bandeau de débogage. Aucune bascule de langue.

| Fichier | Écran et état |
| --- | --- |
| `01-session-expiree.png` | « Votre session a expiré » avec réseau : « Me reconnecter » (72 dp) |
| `02-session-expiree-sans-reseau.png` | Idem sans réseau : la raison « Pas de réseau : la connexion demande le réseau. » s'ajoute, le bouton reste actif |
| `03-session-expiree-sans-reseau-texte-130.png` | Sans réseau, texte à 130 % |
| `04-telephone-desactive.png` | « Ce téléphone est désactivé » : aucun bouton, consigne « Le téléphone ne se reconnecte pas de lui-même. » |
| `05-telephone-desactive-texte-130.png` | « Ce téléphone est désactivé », texte à 130 % |

## Tailles tactiles

72 dp pour « Me reconnecter » (bouton principal, `btn-p tab-btn` de la maquette). « Téléphone désactivé » n'a aucune zone tactile.

## Différences avec la maquette

- « Téléphone désactivé » n'affiche pas le tricycle ni le numéro du téléphone : l'app ne les connaît plus à ce stade (l'état du service est vidé à la fin de session) et aucune valeur n'est inventée. La maquette les montre (« 02 », « DEMO-TAB-02 »).
- La raison « Pas de réseau » est écrite avec le pictogramme d'information des autres écrans de l'app (`ReasonLine`) et non le pictogramme « hors réseau » de la maquette.
- L'en-tête ne porte ni nom ni tricycle, comme la maquette (`sansNom`).
- Aucun des deux écrans n'affirme le sort du service, d'une course en cours ni des actions en file (proposition 32), ni la remise en service du téléphone (proposition 33).
- Limite : l'état « téléphone révoqué » n'existe qu'en mémoire. Après un redémarrage de l'app, la connexion s'ouvre de nouveau ; l'écran « Téléphone désactivé » revient au premier appel qui reçoit `403 TABLET_REVOKED`.
