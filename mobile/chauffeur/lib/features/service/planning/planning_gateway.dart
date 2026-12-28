import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../shift_gateway.dart';
import 'planning_models.dart';

/// Réponse du cœur qui n'a pas la forme du contrat : l'app n'en déduit rien (surtout
/// pas « aucun créneau »).
class UnexpectedPlanningResponse implements Exception {
  const UnexpectedPlanningResponse();

  @override
  String toString() => 'UnexpectedPlanningResponse';
}

/// Accès de l'écran d'accueil au planning du chauffeur. Remplaçable en test
/// ([planningGatewayProvider]).
abstract interface class PlanningGateway {
  /// Créneaux affichables (à venir ou en cours) de la première page. Lève
  /// [NetworkUnavailable] sans réseau, [ApiProblem] si le cœur refuse et
  /// [UnexpectedPlanningResponse] si la réponse n'a pas la forme du contrat.
  Future<List<PlannedShift>> load();
}

/// Lecture de `listMyPlannedShifts` (`docs/api/openapi.yaml`). Aucun paramètre : sans
/// `from`, le cœur commence à l'heure courante ; ni `to`, ni `cursor`, ni `limit` (limite
/// par défaut du contrat). La lecture n'est jamais mise en file.
class ApiPlanningGateway implements PlanningGateway {
  const ApiPlanningGateway(this._transport);

  final ShiftTransport _transport;

  @override
  Future<List<PlannedShift>> load() async {
    final ApiResponse response = await _transport.get(ApiOperation.listMyPlannedShifts);
    if (response.status != 200) throw const UnexpectedPlanningResponse();
    final List<PlannedShift>? shifts = PlannedShift.tryParsePage(response.json);
    if (shifts == null) throw const UnexpectedPlanningResponse();
    return shifts.where((PlannedShift s) => s.isShown).toList(growable: false);
  }
}

/// Accès au planning. Par défaut, le client d'API de la session (même transport que
/// l'écran de service) ; les tests remplacent ce provider par un faux.
final Provider<PlanningGateway> planningGatewayProvider = Provider<PlanningGateway>(
  (Ref ref) => ApiPlanningGateway(ProviderShiftTransport(ref)),
);
