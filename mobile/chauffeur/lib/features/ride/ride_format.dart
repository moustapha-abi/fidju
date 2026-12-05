/// Temps d'arrivée estimé en minutes entières, arrondi vers le haut (jamais 0).
int etaMinutes(int seconds) => seconds <= 0 ? 1 : (seconds + 59) ~/ 60;
