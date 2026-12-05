/// Adresse de l'écran. Accessible sans session : le prix se voit avant toute
/// connexion (ADR 0061, décision 3). Le départ et la destination ne passent
/// jamais par l'adresse (ADR 0068, point 6) : ils sont lus dans
/// `departureProvider` et `destinationSelectionProvider`.
const String priceRoutePath = '/prix';
