/// Espace insécable (U+00A0) : la charte (section 9) interdit U+202F, non
/// vérifié dans la police Outfit embarquée.
const String _nbsp = ' ';

/// Montant en francs CFA entiers (XOF) écrit à la française : chiffres groupés
/// par trois, séparés par une espace insécable (`1500` donne `1 500`).
///
/// L'unité n'est pas ajoutée ici : elle vient du fichier de traduction
/// (`priceAmount`). Un montant négatif n'existe pas (le contrat impose un
/// minimum de 0) : il lève une [ArgumentError].
String formatXofNumber(int amount) {
  if (amount < 0) {
    throw ArgumentError.value(amount, 'amount', 'un montant en francs CFA est positif ou nul');
  }
  final String digits = amount.toString();
  final StringBuffer out = StringBuffer();
  for (int i = 0; i < digits.length; i++) {
    if (i > 0 && (digits.length - i) % 3 == 0) out.write(_nbsp);
    out.write(digits[i]);
  }
  return out.toString();
}
