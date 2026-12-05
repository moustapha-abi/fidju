/// Numéro de téléphone sénégalais : saisie tolérante, forme du contrat.
abstract final class PhoneNumber {
  /// Motif du contrat (`PhoneNumber`) : `+221` suivi de 9 chiffres.
  static final RegExp _contract = RegExp(r'^\+221[0-9]{9}$');

  /// Séparateurs tolérés dans la saisie : espaces (dont insécables), points,
  /// tirets, parenthèses.
  static final RegExp _separators = RegExp(r'[\s  .\-()]');

  /// Forme du contrat (`+221771234567`) de la saisie [raw], ou `null` si elle
  /// n'est pas un numéro sénégalais de 9 chiffres. Accepte « 77 123 45 67 »,
  /// « 771234567 », « +221 77 123 45 67 », « 221771234567 », « 00221771234567 ».
  static String? normalize(String raw) {
    String digits = raw.replaceAll(_separators, '');
    if (digits.startsWith('+')) {
      digits = digits.substring(1);
    } else if (digits.startsWith('00')) {
      digits = digits.substring(2);
    }
    if (digits.length == 12 && digits.startsWith('221')) digits = digits.substring(3);
    if (digits.length != 9) return null;
    final String candidate = '+221$digits';
    return _contract.hasMatch(candidate) ? candidate : null;
  }

  /// Les deux derniers chiffres d'un numéro normalisé.
  static String lastTwoDigits(String normalized) =>
      normalized.substring(normalized.length - 2);

  /// Numéro affiché masqué sauf les deux derniers chiffres : `+221 •• ••• •• 67`.
  /// Les espaces sont insécables (le groupe ne se coupe pas en fin de ligne).
  static String masked(String normalized) =>
      '+221 •• ••• •• ${lastTwoDigits(normalized)}';
}
