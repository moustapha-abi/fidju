/// Kilométrage avec une espace insécable entre les milliers : `12 480`.
String formatKm(int km) {
  final String digits = km.abs().toString();
  final StringBuffer out = StringBuffer(km < 0 ? '-' : '');
  for (int i = 0; i < digits.length; i++) {
    if (i > 0 && (digits.length - i) % 3 == 0) out.write(' ');
    out.write(digits[i]);
  }
  return out.toString();
}

/// Kilométrage avec son unité, séparés par une espace insécable : `12 480 km`
/// ne se coupe jamais entre le nombre et « km ».
String formatKmWithUnit(int km) => '${formatKm(km)}\u00a0km';
