import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart' show StringCharacters;
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../shift_gateway.dart';

/// Ce que l'app retient du profil du chauffeur connecté (issue #837) : l'identifiant du
/// compte et le seul texte affiché. Le numéro, le nom entier et le reste de la réponse de
/// `GET /me` ne sortent pas de [ApiConnectedDriverGateway].
class ConnectedDriver {
  const ConnectedDriver({required this.userId, required this.label});

  /// Identifiant Keycloak du compte (`UserProfile.id`, égal au `sub` de la session).
  final String userId;

  /// « Prénom N. », ou le prénom seul ; `null` quand le profil n'a pas de prénom.
  final String? label;

  @override
  String toString() => 'ConnectedDriver';
}

/// Texte affiché sur le chauffeur connecté (option retenue : prénom et initiale du nom).
/// Sans nom de famille, le prénom seul ; sans prénom, `null` : rien n'est affiché.
String? connectedDriverLabel(String? firstName, String? lastName) {
  final String first = firstName?.trim() ?? '';
  if (first.isEmpty) return null;
  final String last = lastName?.trim() ?? '';
  if (last.isEmpty) return first;
  // Espace insécable : l'initiale ne passe jamais seule à la ligne.
  return '$first\u00a0${last.characters.first.toUpperCase()}.';
}

/// Réponse du cœur qui n'a pas la forme du contrat : l'app n'en déduit rien.
class UnexpectedProfileResponse implements Exception {
  const UnexpectedProfileResponse();

  @override
  String toString() => 'UnexpectedProfileResponse';
}

/// Lecture du profil du chauffeur connecté. Remplaçable en test
/// ([connectedDriverGatewayProvider]).
abstract interface class ConnectedDriverGateway {
  /// Lève [NetworkUnavailable] sans réseau, [ApiProblem] si le cœur refuse et
  /// [UnexpectedProfileResponse] si la réponse n'a pas la forme du contrat.
  Future<ConnectedDriver> load();
}

/// Lecture de `getMyProfile` (`GET /me`, `docs/api/openapi.yaml`). Jamais mise en file.
class ApiConnectedDriverGateway implements ConnectedDriverGateway {
  const ApiConnectedDriverGateway(this._transport);

  final ShiftTransport _transport;

  @override
  Future<ConnectedDriver> load() async {
    final ApiResponse response = await _transport.get(ApiOperation.getMyProfile);
    final Object? json = response.status == 200 ? response.json : null;
    if (json is! Map<String, Object?>) throw const UnexpectedProfileResponse();
    final Object? id = json['id'];
    final Object? first = json['firstName'];
    final Object? last = json['lastName'];
    if (id is! String || id.isEmpty) throw const UnexpectedProfileResponse();
    if ((first != null && first is! String) || (last != null && last is! String)) {
      throw const UnexpectedProfileResponse();
    }
    return ConnectedDriver(userId: id, label: connectedDriverLabel(first as String?, last as String?));
  }
}

/// Accès au profil. Par défaut, le client d'API de la session (même transport que l'écran
/// de service : un `401` ou un téléphone désactivé terminent la session).
final Provider<ConnectedDriverGateway> connectedDriverGatewayProvider = Provider<ConnectedDriverGateway>(
  (Ref ref) => ApiConnectedDriverGateway(ProviderShiftTransport(ref)),
);
