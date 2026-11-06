# Captures des relevés de kilométrage

L1-FLT-02 (issue #112), partie 5b : section « Relevés de kilométrage » de la rubrique « Véhicules et tablettes », saisie d'un relevé manuel et correction d'un relevé au back-office. Contrat : `listOdometerReadings`, `recordOdometerReading` (gestionnaire de flotte et administrateur), `correctOdometerReading` (gestionnaire de flotte seul). Branche `lot1/backoffice-releves-kilometrage`. Captures dans la mise en page réelle (menu latéral, logo, volet), à 1280 px (largeur minimale du back-office) et 1440 px, 1 000 px de haut, en densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`. Compte gestionnaire de flotte.

| Fichier | État |
| --- | --- |
| `01-releves-avec-releve-invalide-*.png` | Relevés du tricycle `DEMO-ZG-01`, du plus récent au plus ancien : date et heure de Dakar, kilométrage, origine, statut. Le relevé de prise de service de 124 600 km (un chiffre en trop) est invalidé : ligne grisée, kilométrage barré mais lisible, badge « Invalidé », heure et auteur de la correction (libellé et rôle de l'`Actor` du contrat), motif, lien vers le relevé de remplacement de 12 460 km. « Corriger » sur les relevés valides seulement |
| `02-formulaire-correction-*.png` | Volet de correction du relevé manuel de 12 300 km : rappel du relevé, règle du contrat, kilométrage correct et motif obligatoire saisis |
| `03-confirmation-correction-*.png` | Confirmation : ancienne valeur barrée, nouvelle valeur, motif, effets de la correction (relevé invalidé et remplacé, kilométrage et échéances recalculés, correction enregistrée au nom du gestionnaire) |
| `04-erreur-422-kilometrage-refuse-*.png` | Valeur hors de l'intervalle des relevés valides voisins (`422 ODOMETER_INVALID`) : retour à la saisie, message au champ et explication en français, saisie gardée |
| `05-correction-enregistree-*.png` | Succès : message avec l'ancienne et la nouvelle valeur, liste relue, relevé corrigé invalidé et barré, relevé de remplacement d'origine « Correction » qui a reçu le focus, entouré sur toute la ligne, colonne « Corriger » comprise |
| `06-saisie-releve-vide-*.png` | Volet « Saisir un relevé de kilométrage » (gestionnaire de flotte et administrateur) : aucune valeur proposée, dernier kilométrage connu rappelé, heure et note facultatives |
| `06-saisie-releve-erreur-kilometrage-inferieur-*.png` | Kilométrage saisi inférieur au dernier relevé valide (`422 ODOMETER_INVALID`) : message sous le champ, qui renvoie un relevé trop élevé vers la correction par le gestionnaire de flotte |
| `07-erreur-409-releve-deja-invalide-*.png` | Relevé corrigé entre-temps depuis un autre poste (« Aminata DÉMO ») : `409 ODOMETER_READING_ALREADY_INVALIDATED` expliqué, plus de confirmation possible, seul « Fermer » reste ; derrière le volet, la liste relue montre la correction enregistrée |
| `08-vehicules-bouton-releves-*.png` | Tableau des véhicules : lien « Relevés » sous le kilométrage de chaque véhicule (nom accessible « Relevés de kilométrage de DEMO-ZG-0x », zone cliquable de 48 px de haut), qui affiche les relevés du véhicule dans la section et y place le focus. La colonne d'actions ne garde que « Modifier » ; l'intitulé « Places passagers » passe sur deux lignes, et le tableau tient en entier à 1280 px, IMEI de la tablette compris (vérifié par le script : aucune cellule sous la colonne d'actions, aucun défilement horizontal) |

## Méthode

- Back-office construit en local avec une session simulée à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : gestionnaire « Fatou DÉMO » (compte connecté), plaques `DEMO-ZG-01` à `DEMO-ZG-03`, kilométrages et motifs inventés. Le script vérifie qu'aucun numéro de téléphone ni aucune clé de traduction brute n'apparaît dans la page.
- Page servie depuis `http://127.0.0.1` : la clé `Idempotency-Key` est tirée par `crypto.randomUUID`, disponible seulement dans un contexte sécurisé, comme en recette.
