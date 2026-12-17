/// Identifiant du client Keycloak d'un téléphone : `fidju-tablette-<UUID>` (ADR 0040 et 0087).
///
/// L'UUID est écrit en minuscules, comme le copie le back-office et comme l'attend
/// `infra/scripts/enroler-tablette.sh` : une majuscule est refusée, jamais convertie.
final RegExp _tabletClientIdPattern = RegExp(
  r'^fidju-tablette-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$',
);

/// Vrai si [value] a exactement la forme `fidju-tablette-<UUID>`, sans espace ni
/// retour à la ligne autour (le texte collé est rogné avant par l'appelant).
bool isTabletClientId(String value) => _tabletClientIdPattern.hasMatch(value);
