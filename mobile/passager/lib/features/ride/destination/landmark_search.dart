import 'landmark.dart';

/// Nombre minimal de lettres saisies avant de filtrer la liste.
const int minSearchLength = 2;

const Map<String, String> _folded = <String, String>{
  'à': 'a', 'á': 'a', 'â': 'a', 'ã': 'a', 'ä': 'a', 'å': 'a',
  'ç': 'c',
  'è': 'e', 'é': 'e', 'ê': 'e', 'ë': 'e',
  'ì': 'i', 'í': 'i', 'î': 'i', 'ï': 'i',
  'ñ': 'n',
  'ò': 'o', 'ó': 'o', 'ô': 'o', 'õ': 'o', 'ö': 'o',
  'ù': 'u', 'ú': 'u', 'û': 'u', 'ü': 'u',
  'ý': 'y', 'ÿ': 'y',
  'œ': 'oe', 'æ': 'ae', 'ß': 'ss',
  '’': ' ', '\'': ' ', '-': ' ', '_': ' ', ' ': ' ',
};

final RegExp _spaces = RegExp(r'\s+');

/// Texte sans accent ni majuscule, apostrophes et traits d'union réduits à une
/// espace, espaces multiples réunies et bords retirés : « Hôpital Régional »
/// et « hopital  regional » s'écrivent pareil.
String normalizeForSearch(String input) {
  final StringBuffer out = StringBuffer();
  for (final int rune in input.toLowerCase().runes) {
    final String char = String.fromCharCode(rune);
    out.write(_folded[char] ?? char);
  }
  return out.toString().split(_spaces).where((String w) => w.isNotEmpty).join(' ');
}

int _byName(Landmark a, Landmark b) {
  final int byNormalized = normalizeForSearch(a.name).compareTo(normalizeForSearch(b.name));
  if (byNormalized != 0) return byNormalized;
  final int byName = a.name.compareTo(b.name);
  return byName != 0 ? byName : a.id.compareTo(b.id);
}

/// Tous les repères par ordre alphabétique du nom (sans tenir compte des accents ni des majuscules).
List<Landmark> sortedAlphabetically(Iterable<Landmark> landmarks) =>
    landmarks.toList()..sort(_byName);

/// Recherche locale dans la liste validée, sans aucun appel réseau.
///
/// Sous [minSearchLength] lettres (champ vide ou une seule lettre), la liste
/// complète est rendue par ordre alphabétique. Sinon, les repères dont le nom
/// ou le quartier contient la saisie, les noms qui commencent par la saisie
/// d'abord, chaque groupe par ordre alphabétique.
List<Landmark> searchLandmarks(Iterable<Landmark> landmarks, String query) {
  final String needle = normalizeForSearch(query);
  if (needle.length < minSearchLength) return sortedAlphabetically(landmarks);
  final List<Landmark> prefix = <Landmark>[];
  final List<Landmark> other = <Landmark>[];
  for (final Landmark landmark in landmarks) {
    final String name = normalizeForSearch(landmark.name);
    if (name.startsWith(needle)) {
      prefix.add(landmark);
    } else if (name.contains(needle) ||
        normalizeForSearch(landmark.neighborhood ?? '').contains(needle)) {
      other.add(landmark);
    }
  }
  return <Landmark>[...(prefix..sort(_byName)), ...(other..sort(_byName))];
}
