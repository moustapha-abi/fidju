# Captures des encaissements d'une remise de caisse

Suite de `../2026-11-06-backoffice-remises-de-caisse/` (partie 3a) et `../2026-11-06-backoffice-validation-remise-de-caisse/` (partie 3b).

L1-DRV-02 (issue #208), partie 4b : véhicule porté par la remise et section « Encaissements en espèces » dans le détail d'une remise, rubrique « Caisse ». Contrat : `listCashHandoverPayments` (gestionnaire de flotte et administrateur), `getCashHandover` (véhicule). Branche `lot1/backoffice-encaissements-remise`. Captures dans la mise en page réelle (menu latéral, logo, volet de détail), à 1280 px (largeur minimale du back-office) et 1440 px, en densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`.

| Fichier | État |
| --- | --- |
| `01-encaissements-ecarts-motifs-*.png` | Compte gestionnaire de flotte. Remise à valider (4 100 FCFA attendus, écart déclaré « Excédent de 100 FCFA ») : section « Encaissements en espèces », compteur « 4 encaissements affichés sur 6 », une carte par encaissement (heure, montant dû, montant déclaré, écart écrit en mots, motif ou « Aucun motif saisi ») |
| `02-encaissements-page-suivante-*.png` | Après « Afficher plus d'encaissements » : les 6 encaissements, dont un excédent de 200 FCFA avec son motif ; le bouton a disparu, le formulaire de validation suit |
| `04-encaissements-vide-*.png` | Remise sans course payée en espèces (0 FCFA attendu) : état vide « Aucune course de ce service n'a été payée en espèces. » |
| `05-encaissements-erreur-reseau-administrateur-*.png` | Compte administrateur (lecture seule) : lecture des encaissements en échec réseau, message et bouton « Réessayer » ; le reste du détail reste affiché, avec le véhicule dans la section « Service » |
| `06-vue-operateur-sans-caisse-*.png` | Compte opérateur d'exploitation : pas de rubrique « Caisse » dans le menu, accès direct refusé |

La capture `03-service-vehicule-*.png` produite avec cette série était identique, octet pour octet, à la capture 02 : elle ne montre pas la section « Service ». Elle n'est pas versée ; elle est à refaire, volet défilé jusqu'au véhicule (plaque et numéro de parc).

## Méthode

- Back-office construit en local avec une session simulée à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : chauffeurs « Modou DÉMO », « Awa DÉMO », « Lamine DÉMO », opérateur « Ousmane DÉMO », matricules `CH-DEMO-01` à `CH-DEMO-03`, plaques `DEMO-ZG-01` à `DEMO-ZG-03`, montants et motifs inventés (marqués « démo »).
