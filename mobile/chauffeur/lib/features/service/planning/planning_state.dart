import 'planning_models.dart';

/// Ce que le téléphone sait du planning, pour la session en cours.
///
/// [shifts] est la dernière version reçue (`null` : rien n'a été reçu), [receivedAt]
/// l'instant de sa réception. Elle n'est gardée qu'en mémoire : aucun planning n'est
/// écrit sur le téléphone (la base locale chiffrée n'est pas encore là).
class PlanningState {
  const PlanningState({this.loading = false, this.failed = false, this.shifts, this.receivedAt});

  /// Une lecture est en cours.
  final bool loading;

  /// La dernière lecture a échoué (coupure, refus, réponse illisible) : [shifts], s'il y
  /// en a, est une version plus ancienne.
  final bool failed;

  /// Dernière version reçue, `null` si aucune lecture n'a abouti.
  final List<PlannedShift>? shifts;

  /// Instant de réception de [shifts].
  final DateTime? receivedAt;

  /// Vrai si une version a été reçue (même vide).
  bool get hasVersion => shifts != null && receivedAt != null;

  PlanningState copyWith({bool? loading, bool? failed}) => PlanningState(
    loading: loading ?? this.loading,
    failed: failed ?? this.failed,
    shifts: shifts,
    receivedAt: receivedAt,
  );
}
