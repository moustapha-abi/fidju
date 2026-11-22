import 'package:fidju_shared/fidju_shared.dart';

import 'landmark.dart';

/// Appel `listLandmarks` du contrat : la liste complète des repères.
///
/// L'appel part **sans en-tête `Authorization`** : la liste est servie sans
/// compte (ADR 0061, décision 3) et identique avec ou sans jeton ; le passager
/// choisit sa destination avant de se connecter. Les pages sont lues par
/// curseur jusqu'à la dernière.
class LandmarkApi {
  /// Crée l'appel au-dessus du client d'API commun.
  const LandmarkApi(this._client);

  final ApiClient _client;

  /// Taille de page demandée (maximum du contrat).
  static const int pageSize = 100;

  /// Garde-fou : nombre de pages au-delà duquel la réponse est jugée incohérente.
  static const int maxPages = 100;

  /// Lit toutes les pages. Lève [NetworkUnavailable] ou [ApiProblem] selon
  /// l'échec, et [FormatException] si une réponse ne respecte pas le contrat.
  Future<List<Landmark>> listAll() async {
    final Map<String, Landmark> byId = <String, Landmark>{};
    final Set<String> seenCursors = <String>{};
    String? cursor;
    for (int page = 0; page < maxPages; page++) {
      final ApiResponse response = await _client.get(
        ApiOperation.listLandmarks.path,
        query: <String, String>{'limit': '$pageSize', if (cursor != null) 'cursor': cursor},
        authenticated: false,
      );
      final Object? json = response.json;
      if (json is! Map<String, Object?>) throw const FormatException('page de repères invalide');
      final Object? items = json['items'];
      if (items is! List<Object?>) throw const FormatException('liste de repères absente');
      for (final Object? item in items) {
        final Landmark landmark = Landmark.fromJson(item);
        byId[landmark.id] = landmark;
      }
      final Object? next = json['nextCursor'];
      if (next == null) return byId.values.toList(growable: false);
      if (next is! String || next.isEmpty || !seenCursors.add(next)) {
        throw const FormatException('curseur invalide');
      }
      cursor = next;
    }
    throw const FormatException('trop de pages');
  }
}
