/// Montant en francs CFA avec une espace insécable entre les milliers : `1 400`.
/// L'unité est écrite par le texte de l'écran (`offerAmountValue`).
String formatXof(int amount) {
  final String digits = amount.abs().toString();
  final StringBuffer out = StringBuffer(amount < 0 ? '-' : '');
  for (int i = 0; i < digits.length; i++) {
    if (i > 0 && (digits.length - i) % 3 == 0) out.write(' ');
    out.write(digits[i]);
  }
  return out.toString();
}

/// Distance au départ : `850 m` sous le kilomètre, sinon `1,2 km` (une décimale,
/// virgule française, rien après la virgule si le compte est rond).
String formatDistance(int meters) {
  if (meters < 1000) return '$meters m';
  final int tenths = (meters / 100).round();
  final int whole = tenths ~/ 10;
  final int decimal = tenths % 10;
  return decimal == 0 ? '$whole km' : '$whole,$decimal km';
}

/// Temps d'arrivée estimé : `4 min`, arrondi à la minute supérieure, une minute au
/// moins.
String formatMinutes(int seconds) {
  final int minutes = (seconds / 60).ceil();
  return '${minutes < 1 ? 1 : minutes} min';
}

/// Seconde entière restante : un reste de 400 ms compte pour 1 s (l'écran n'affiche
/// jamais « 0 s » tant que la proposition est ouverte).
int remainingSeconds(Duration remaining) => (remaining.inMilliseconds / 1000).ceil();
